package com.bookie.integrations.outlook;

import com.microsoft.aad.msal4j.*;
import java.net.MalformedURLException;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.collections4.CollectionUtils;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Slf4j
@Service
public class MsalTokenService implements OutlookAuthorization {

  // translateExchangeIds requires User.Read; OneDrive writes stay confined to Apps/Bookie via
  // Files.ReadWrite.AppFolder unless the user separately grants read-only Files.Read for external
  // scanner import folders.
  static final Set<String> DEFAULT_SCOPES =
      Set.of("Mail.ReadWrite", "Files.ReadWrite.AppFolder", "User.Read", "offline_access");
  static final Set<String> WHOLE_DRIVE_READ_SCOPES =
      Set.of(
          "Mail.ReadWrite",
          "Files.ReadWrite.AppFolder",
          "Files.Read",
          "User.Read",
          "offline_access");
  static final String RECONNECT_REQUIRED_REASON =
      "Outlook reconnection required: permissions have changed";

  private static final int TOKEN_EXPIRY_BUFFER_MINUTES = 5;
  private static final String GRAPH_SCOPE_PREFIX = "https://graph.microsoft.com/";

  private final OutlookProperties properties;
  private final MsalClient msalClient;
  private final Clock clock;
  // Cached result avoids a network round-trip on every Graph API call; refreshed only when
  // the token is within TOKEN_EXPIRY_BUFFER_MINUTES of expiry.
  private final AtomicReference<IAuthenticationResult> cachedToken = new AtomicReference<>();
  private final AtomicReference<String> pendingOauthState = new AtomicReference<>();
  private volatile boolean pendingDesktopClient;
  private volatile boolean pendingIncludeWholeDriveRead;
  private volatile Boolean wholeDriveReadGranted;

  @Autowired
  public MsalTokenService(
      OutlookTokenRepository tokenRepository,
      OutlookProperties properties,
      TokenCacheCrypto tokenCacheCrypto,
      Clock clock) {
    this(buildClient(tokenRepository, properties, tokenCacheCrypto), properties, clock);
  }

  MsalTokenService(MsalClient msalClient, OutlookProperties properties, Clock clock) {
    this.msalClient = msalClient;
    this.properties = properties;
    this.clock = clock;
  }

  static MsalClient buildClient(
      OutlookTokenRepository tokenRepository,
      OutlookProperties properties,
      TokenCacheCrypto tokenCacheCrypto) {
    if (StringUtils.isBlank(properties.clientId())) {
      return null;
    }
    try {
      PublicClientApplication app =
          PublicClientApplication.builder(properties.clientId())
              .authority("https://login.microsoftonline.com/consumers/")
              .setTokenCacheAccessAspect(
                  new DatabaseTokenCacheAspect(tokenRepository, tokenCacheCrypto))
              .build();
      return new PublicClientMsalAdapter(app);
    } catch (MalformedURLException e) {
      throw new IllegalStateException("Invalid MSAL authority URL", e);
    }
  }

  @Override
  public String getAuthorizationUrl() {
    return getAuthorizationUrl(false, false);
  }

  @Override
  public String getAuthorizationUrl(boolean desktopClient) {
    return getAuthorizationUrl(desktopClient, false);
  }

  @Override
  public String getAuthorizationUrl(boolean desktopClient, boolean includeWholeDriveRead) {
    MsalClient client = requireMsalClient();
    String state = UUID.randomUUID().toString();
    pendingDesktopClient = desktopClient;
    pendingIncludeWholeDriveRead =
        includeWholeDriveRead || Boolean.TRUE.equals(wholeDriveReadGranted);
    pendingOauthState.set(state);
    Set<String> scopes = pendingIncludeWholeDriveRead ? WHOLE_DRIVE_READ_SCOPES : DEFAULT_SCOPES;
    return client.authorizationUrl(properties.redirectUri(), scopes, state);
  }

  @Override
  public boolean isDesktopClient() {
    return pendingDesktopClient;
  }

  @Override
  public boolean consumeDesktopClientFlag() {
    boolean desktop = pendingDesktopClient;
    pendingDesktopClient = false;
    return desktop;
  }

  @Override
  public boolean validateState(String state) {
    if (state == null) {
      return false;
    }
    AtomicBoolean matched = new AtomicBoolean();
    pendingOauthState.getAndUpdate(expected -> {
      boolean match = state.equals(expected);
      matched.set(match);
      return match ? null : expected;
    });
    return matched.get();
  }

  @Override
  public void handleCallback(String code) {
    MsalClient client = requireMsalClient();
    boolean includeRead = pendingIncludeWholeDriveRead;
    pendingIncludeWholeDriveRead = false;
    Set<String> requestedScopes = includeRead ? WHOLE_DRIVE_READ_SCOPES : DEFAULT_SCOPES;
    try {
      IAuthenticationResult result =
          client.acquireByCode(code, properties.redirectUri(), requestedScopes);
      cachedToken.set(result);
      wholeDriveReadGranted = hasWholeDriveReadScope(result);
    } catch (Exception e) {
      throw new ResponseStatusException(
          HttpStatus.INTERNAL_SERVER_ERROR, "Token exchange failed: " + e.getMessage());
    }
  }

  @Override
  public boolean isConnected() {
    if (msalClient == null) {
      return false;
    }
    IAuthenticationResult cached = cachedToken.get();
    if (cached != null && tokenExpiresAfter(cached, TOKEN_EXPIRY_BUFFER_MINUTES)) {
      return true;
    }
    try {
      return refreshIfAccountPresent(msalClient).isPresent();
    } catch (Exception e) {
      return false;
    }
  }

  @Override
  public boolean hasWholeDriveRead() {
    if (!isConnected()) {
      return false;
    }
    return Boolean.TRUE.equals(wholeDriveReadGranted);
  }

  @Override
  public String getValidAccessToken() {
    requireMsalClient();
    IAuthenticationResult cached = cachedToken.get();
    if (cached != null && tokenExpiresAfter(cached, TOKEN_EXPIRY_BUFFER_MINUTES)) {
      return cached.accessToken();
    }
    return refreshAccessToken().accessToken();
  }

  private IAuthenticationResult refreshAccessToken() {
    MsalClient client = requireMsalClient();
    return refreshIfAccountPresent(client)
        .orElseThrow(
            () -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Outlook not connected"));
  }

  private Optional<IAuthenticationResult> refreshIfAccountPresent(MsalClient client) {
    Set<IAccount> accounts = Set.of();
    try {
      accounts = client.accounts();
      if (accounts.isEmpty()) {
        return Optional.empty();
      }
      IAccount account = accounts.iterator().next();
      Boolean knownReadGrant = wholeDriveReadGranted;
      if (!Boolean.FALSE.equals(knownReadGrant)) {
        try {
          IAuthenticationResult extended = client.acquireSilently(WHOLE_DRIVE_READ_SCOPES, account);
          cachedToken.set(extended);
          wholeDriveReadGranted = hasWholeDriveReadScope(extended);
          return Optional.of(extended);
        } catch (Exception extendedFailure) {
          if (!isCausedByInteractionRequired(extendedFailure)) {
            throw extendedFailure;
          }
          // Account has not consented to Files.Read; fall back to AppFolder-only scopes.
          wholeDriveReadGranted = false;
        }
      }
      IAuthenticationResult result = client.acquireSilently(DEFAULT_SCOPES, account);
      cachedToken.set(result);
      wholeDriveReadGranted = hasWholeDriveReadScope(result);
      return Optional.of(result);
    } catch (Exception e) {
      if (isCausedByInteractionRequired(e)) {
        cachedToken.set(null);
        wholeDriveReadGranted = null;
        evictAccounts(client, accounts);
        log.warn(
            "Outlook token requires interactive reconnection (permissions changed or revoked);"
                + " cleared cached account");
        throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, RECONNECT_REQUIRED_REASON);
      }
      throw new ResponseStatusException(
          HttpStatus.UNAUTHORIZED, "Token refresh failed: " + e.getMessage());
    }
  }

  private void evictAccounts(MsalClient client, Set<IAccount> accounts) {
    for (IAccount account : CollectionUtils.emptyIfNull(accounts)) {
      try {
        client.removeAccount(account);
      } catch (Exception ex) {
        log.warn("Failed to remove invalidated Outlook account from token cache", ex);
      }
    }
  }

  static boolean hasWholeDriveReadScope(IAuthenticationResult result) {
    if (result == null || StringUtils.isBlank(result.scopes())) {
      return false;
    }
    return Arrays.stream(result.scopes().trim().split("\\s+"))
        .map(scope -> scope.toLowerCase(Locale.ROOT))
        .map(scope ->
            scope.startsWith(GRAPH_SCOPE_PREFIX)
                ? scope.substring(GRAPH_SCOPE_PREFIX.length())
                : scope)
        .anyMatch(scope -> "files.read".equals(scope) || "files.readwrite".equals(scope));
  }

  private boolean isCausedByInteractionRequired(Throwable t) {
    while (t != null) {
      if (t instanceof MsalInteractionRequiredException) {
        return true;
      }
      t = t.getCause();
    }
    return false;
  }

  private boolean tokenExpiresAfter(IAuthenticationResult result, int bufferMinutes) {
    return result
        .expiresOnDate()
        .toInstant()
        .isAfter(Instant.now(clock).plus(bufferMinutes, ChronoUnit.MINUTES));
  }

  private MsalClient requireMsalClient() {
    if (msalClient == null) {
      throw new ResponseStatusException(
          HttpStatus.SERVICE_UNAVAILABLE,
          "Outlook integration is not configured (missing OUTLOOK_CLIENT_ID)");
    }
    return msalClient;
  }

  private static final class PublicClientMsalAdapter implements MsalClient {

    private final PublicClientApplication app;

    private PublicClientMsalAdapter(PublicClientApplication app) {
      this.app = app;
    }

    @Override
    public String authorizationUrl(String redirectUri, Set<String> scopes, String state) {
      AuthorizationRequestUrlParameters params =
          AuthorizationRequestUrlParameters.builder(redirectUri, scopes).state(state).build();
      return app.getAuthorizationRequestUrl(params).toString();
    }

    @Override
    public IAuthenticationResult acquireByCode(String code, String redirectUri, Set<String> scopes)
        throws Exception {
      AuthorizationCodeParameters params =
          AuthorizationCodeParameters.builder(code, new URI(redirectUri)).scopes(scopes).build();
      return app.acquireToken(params).get();
    }

    @Override
    public IAuthenticationResult acquireSilently(Set<String> scopes, IAccount account)
        throws Exception {
      SilentParameters params = SilentParameters.builder(scopes, account).build();
      return app.acquireTokenSilently(params).get();
    }

    @Override
    public Set<IAccount> accounts() throws Exception {
      return app.getAccounts().get();
    }

    @Override
    public void removeAccount(IAccount account) throws Exception {
      app.removeAccount(account).get();
    }
  }
}
