package com.bookie.integrations.outlook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.microsoft.aad.msal4j.IAccount;
import com.microsoft.aad.msal4j.IAuthenticationResult;
import com.microsoft.aad.msal4j.MsalInteractionRequiredException;
import com.microsoft.aad.msal4j.MsalServiceException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Date;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

@ExtendWith(MockitoExtension.class)
class MsalTokenServiceTest {

  private static final Instant NOW = Instant.parse("2026-09-22T19:00:00Z");
  private static final Clock FIXED_CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
  private static final OutlookProperties PROPERTIES =
      new OutlookProperties(
          "client-id", "secret", "tenant", "http://localhost:48763/api/outlook/callback");

  @Mock private MsalClient msalClient;
  private MsalTokenService service;

  @BeforeEach
  void setUp() {
    service = new MsalTokenService(msalClient, PROPERTIES, FIXED_CLOCK);
  }

  private static MsalTokenService newServiceWithMissingClientId() {
    OutlookTokenRepository tokenRepository = mock(OutlookTokenRepository.class);
    TokenCacheCrypto tokenCacheCrypto = mock(TokenCacheCrypto.class);
    OutlookProperties properties =
        new OutlookProperties("", "secret", "tenant", "http://localhost");
    return new MsalTokenService(tokenRepository, properties, tokenCacheCrypto, FIXED_CLOCK);
  }

  private String capturePendingState(boolean desktop, boolean includeWholeDriveRead) {
    AtomicReference<String> captured = new AtomicReference<>();
    when(msalClient.authorizationUrl(eq(PROPERTIES.redirectUri()), any(), anyString()))
        .thenAnswer(inv -> {
          captured.set(inv.getArgument(2));
          Set<String> scopes = inv.getArgument(1);
          return "https://login.example.test/authorize?scopes="
              + String.join(",", scopes)
              + "&state="
              + captured.get();
        });
    service.getAuthorizationUrl(desktop, includeWholeDriveRead);
    return captured.get();
  }

  private static IAuthenticationResult authResult(
      String accessToken, Instant expiresAt, String scopes) {
    IAuthenticationResult result = mock(IAuthenticationResult.class);
    org.mockito.Mockito.lenient().when(result.accessToken()).thenReturn(accessToken);
    org.mockito.Mockito.lenient().when(result.expiresOnDate()).thenReturn(Date.from(expiresAt));
    org.mockito.Mockito.lenient().when(result.scopes()).thenReturn(scopes);
    return result;
  }

  @Nested
  class ValidateState {

    @Test
    void returnsFalseWhenNoPendingState() {
      assertThat(service.validateState("any-state")).isFalse();
    }

    @Test
    void returnsFalseWhenStateDoesNotMatchWithoutConsumingPendingState() {
      String state = capturePendingState(false, false);
      assertThat(service.validateState("wrong-state")).isFalse();
      assertThat(service.validateState(state)).isTrue();
    }

    @Test
    void returnsTrueWhenStateMatchesAndConsumesOnFirstCall() {
      String state = capturePendingState(false, false);
      assertThat(service.validateState(state)).isTrue();
      assertThat(service.validateState(state)).isFalse();
    }

    @Test
    void returnsFalseForNullStateWithoutConsumingPendingState() {
      String state = capturePendingState(false, false);
      assertThat(service.validateState(null)).isFalse();
      assertThat(service.validateState(state)).isTrue();
    }
  }

  @Nested
  class MissingOutlookConfiguration {

    @Test
    void constructorDoesNotThrowWhenClientIdMissing() {
      assertThatCode(MsalTokenServiceTest::newServiceWithMissingClientId)
          .doesNotThrowAnyException();
    }

    @Test
    void isConnectedAndWholeDriveReadReturnFalseWhenClientIdMissing() {
      MsalTokenService svc = newServiceWithMissingClientId();
      assertThat(svc.isConnected()).isFalse();
      assertThat(svc.hasWholeDriveRead()).isFalse();
    }

    @Test
    void getAuthorizationUrlThrowsServiceUnavailableWhenClientIdMissing() {
      MsalTokenService svc = newServiceWithMissingClientId();

      assertThatThrownBy(svc::getAuthorizationUrl)
          .isInstanceOf(ResponseStatusException.class)
          .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
          .isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
    }
  }

  @Nested
  class AuthorizationScopes {

    @Test
    void requestsAppFolderAndUserReadWithoutWholeDriveWriteByDefault() {
      MsalTokenService publicCtorService =
          new MsalTokenService(
              mock(OutlookTokenRepository.class),
              PROPERTIES,
              mock(TokenCacheCrypto.class),
              FIXED_CLOCK);

      String url = publicCtorService.getAuthorizationUrl();
      assertThat(url)
          .contains("response_mode=form_post")
          .doesNotContain("response_mode=query")
          .contains("User.Read")
          .contains("Files.ReadWrite.AppFolder")
          .doesNotContain("Files.ReadWrite+")
          .doesNotContain("Files.ReadWrite%20");
      assertThat(publicCtorService.consumeDesktopClientFlag()).isFalse();
    }

    @Test
    void tracksDesktopClientAndIncrementalWholeDriveReadScopes() {
      when(msalClient.authorizationUrl(
              eq(PROPERTIES.redirectUri()), eq(MsalTokenService.WHOLE_DRIVE_READ_SCOPES), any()))
          .thenReturn("https://login.example.test/incremental");

      assertThat(service.getAuthorizationUrl(true, true))
          .isEqualTo("https://login.example.test/incremental");
      assertThat(service.isDesktopClient()).isTrue();
      assertThat(service.consumeDesktopClientFlag()).isTrue();
      assertThat(service.isDesktopClient()).isFalse();
      assertThat(service.consumeDesktopClientFlag()).isFalse();
    }
  }

  @Nested
  class CallbackAndSilentRefresh {

    @Test
    void callbackExchangesIncrementalScopesUpdatesCachedTokenAndReportsReadGrant()
        throws Exception {
      capturePendingState(true, true);
      IAuthenticationResult granted =
          authResult(
              "token-with-read",
              NOW.plusSeconds(3600),
              "Mail.ReadWrite Files.ReadWrite.AppFolder https://graph.microsoft.com/Files.Read User.Read");
      when(msalClient.acquireByCode(
              "auth-code", PROPERTIES.redirectUri(), MsalTokenService.WHOLE_DRIVE_READ_SCOPES))
          .thenReturn(granted);

      service.handleCallback("auth-code");

      assertThat(service.isConnected()).isTrue();
      assertThat(service.getValidAccessToken()).isEqualTo("token-with-read");
      assertThat(service.hasWholeDriveRead()).isTrue();
      verify(msalClient, never()).accounts();
      verify(msalClient, never()).acquireSilently(any(), any());
    }

    @Test
    void coldStartSilentRefreshFallsBackToAppFolderScopesWhenFilesReadNotConsented()
        throws Exception {
      IAccount account = mock(IAccount.class);
      when(msalClient.accounts()).thenReturn(Set.of(account));
      MsalInteractionRequiredException interactionRequired =
          mock(MsalInteractionRequiredException.class);
      when(msalClient.acquireSilently(MsalTokenService.WHOLE_DRIVE_READ_SCOPES, account))
          .thenThrow(interactionRequired);
      IAuthenticationResult appFolderOnly =
          authResult(
              "appfolder-token",
              NOW.plusSeconds(3600),
              "Mail.ReadWrite Files.ReadWrite.AppFolder User.Read");
      when(msalClient.acquireSilently(MsalTokenService.DEFAULT_SCOPES, account))
          .thenReturn(appFolderOnly);

      assertThat(service.getValidAccessToken()).isEqualTo("appfolder-token");
      assertThat(service.hasWholeDriveRead()).isFalse();
    }

    @Test
    void refreshesExpiredCachedTokenAtFiveMinuteBufferBoundary() throws Exception {
      IAccount account = mock(IAccount.class);
      when(msalClient.accounts()).thenReturn(Set.of(account));
      capturePendingState(false, false);
      IAuthenticationResult expiring =
          authResult(
              "expiring-token",
              NOW.plusSeconds(300),
              "Mail.ReadWrite Files.ReadWrite.AppFolder User.Read");
      when(msalClient.acquireByCode(
              "code-1", PROPERTIES.redirectUri(), MsalTokenService.DEFAULT_SCOPES))
          .thenReturn(expiring);
      service.handleCallback("code-1");

      IAuthenticationResult refreshed =
          authResult(
              "fresh-token", NOW.plusSeconds(3600), "Mail.ReadWrite Files.ReadWrite User.Read");
      when(msalClient.acquireSilently(MsalTokenService.DEFAULT_SCOPES, account))
          .thenReturn(refreshed);

      assertThat(service.getValidAccessToken()).isEqualTo("fresh-token");
      assertThat(service.hasWholeDriveRead()).isTrue();
    }

    @Test
    void clearsCacheEvictsAccountAndReturnsUnauthorizedWhenSilentRefreshRequiresInteraction()
        throws Exception {
      IAccount account = mock(IAccount.class);
      when(msalClient.accounts()).thenReturn(Set.of(account));
      MsalInteractionRequiredException interaction = mock(MsalInteractionRequiredException.class);
      java.util.concurrent.ExecutionException wrapped =
          new java.util.concurrent.ExecutionException("msal failed", interaction);
      when(msalClient.acquireSilently(any(), eq(account))).thenThrow(wrapped);

      assertThatThrownBy(() -> service.getValidAccessToken())
          .isInstanceOfSatisfying(
              ResponseStatusException.class,
              ex -> {
                assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
                assertThat(ex.getReason()).contains("reconnection required");
              });

      verify(msalClient).removeAccount(account);
    }

    @Test
    void stillThrowsReconnectRequiredWhenAccountRemovalFails() throws Exception {
      IAccount account = mock(IAccount.class);
      when(msalClient.accounts()).thenReturn(Set.of(account));
      MsalInteractionRequiredException interaction = mock(MsalInteractionRequiredException.class);
      when(msalClient.acquireSilently(any(), eq(account))).thenThrow(interaction);
      org.mockito.Mockito.doThrow(new IllegalStateException("cache write failure"))
          .when(msalClient)
          .removeAccount(account);

      assertThatThrownBy(() -> service.getValidAccessToken())
          .isInstanceOfSatisfying(
              ResponseStatusException.class,
              ex -> {
                assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
                assertThat(ex.getReason()).isEqualTo(MsalTokenService.RECONNECT_REQUIRED_REASON);
              });
    }

    @Test
    void returnsNotConnectedWhenNoAccountsAreCached() throws Exception {
      when(msalClient.accounts()).thenReturn(Set.of());

      assertThatThrownBy(() -> service.getValidAccessToken())
          .isInstanceOfSatisfying(
              ResponseStatusException.class,
              ex -> {
                assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
                assertThat(ex.getReason()).isEqualTo("Outlook not connected");
              });
    }

    @Test
    void mapsNonInteractionRefreshErrorsToUnauthorizedWithoutEvictingAccount() throws Exception {
      IAccount account = mock(IAccount.class);
      when(msalClient.accounts()).thenReturn(Set.of(account));
      when(msalClient.acquireSilently(any(), eq(account)))
          .thenThrow(new MsalServiceException("network down", "service_error"));

      assertThatThrownBy(() -> service.getValidAccessToken())
          .isInstanceOfSatisfying(
              ResponseStatusException.class,
              ex -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED));

      verify(msalClient, never()).removeAccount(any());
    }
  }

  @Nested
  class ConnectionValidation {

    @Test
    void returnsFalseWithoutRefreshingWhenNoAccountIsCached() throws Exception {
      when(msalClient.accounts()).thenReturn(Set.of());

      assertThat(service.isConnected()).isFalse();
      assertThat(service.hasWholeDriveRead()).isFalse();
      verify(msalClient, never()).acquireSilently(any(), any());
    }

    @Test
    void warmsCachedTokenOnColdStartWhenSilentRefreshSucceeds() throws Exception {
      IAccount account = mock(IAccount.class);
      when(msalClient.accounts()).thenReturn(Set.of(account));
      IAuthenticationResult extended =
          authResult(
              "cold-read-token",
              NOW.plusSeconds(3600),
              "Mail.ReadWrite Files.ReadWrite.AppFolder Files.Read User.Read");
      when(msalClient.acquireSilently(MsalTokenService.WHOLE_DRIVE_READ_SCOPES, account))
          .thenReturn(extended);

      assertThat(service.isConnected()).isTrue();
      assertThat(service.hasWholeDriveRead()).isTrue();
      assertThat(service.getValidAccessToken()).isEqualTo("cold-read-token");
      verify(msalClient).accounts();
      verify(msalClient).acquireSilently(MsalTokenService.WHOLE_DRIVE_READ_SCOPES, account);
    }

    @Test
    void evictsStaleScopeAccountAndReportsDisconnectedOnColdStart() throws Exception {
      IAccount account = mock(IAccount.class);
      when(msalClient.accounts()).thenReturn(Set.of(account));
      MsalInteractionRequiredException interaction = mock(MsalInteractionRequiredException.class);
      when(msalClient.acquireSilently(any(), eq(account))).thenThrow(interaction);

      assertThat(service.isConnected()).isFalse();
      verify(msalClient).removeAccount(account);
    }

    @Test
    void preservesCachedAccountWhenColdStartRefreshFailsTransiently() throws Exception {
      IAccount account = mock(IAccount.class);
      when(msalClient.accounts()).thenReturn(Set.of(account));
      when(msalClient.acquireSilently(any(), eq(account)))
          .thenThrow(new MsalServiceException("temporarily unavailable", "503"));

      assertThat(service.isConnected()).isFalse();
      verify(msalClient, never()).removeAccount(any());
    }

    @Test
    void refreshesExpiringCachedTokenDuringConnectionCheck() throws Exception {
      IAccount account = mock(IAccount.class);
      when(msalClient.accounts()).thenReturn(Set.of(account));
      capturePendingState(false, false);
      IAuthenticationResult expiring =
          authResult(
              "expiring-token",
              NOW.plusSeconds(300),
              "Mail.ReadWrite Files.ReadWrite.AppFolder User.Read");
      when(msalClient.acquireByCode(
              "code-exp", PROPERTIES.redirectUri(), MsalTokenService.DEFAULT_SCOPES))
          .thenReturn(expiring);
      service.handleCallback("code-exp");

      MsalInteractionRequiredException interaction = mock(MsalInteractionRequiredException.class);
      when(msalClient.acquireSilently(MsalTokenService.DEFAULT_SCOPES, account))
          .thenThrow(interaction);

      assertThat(service.isConnected()).isFalse();
      verify(msalClient).removeAccount(account);
    }

    @Test
    void publicClientAdapterPersistsAccountRemovalThroughTokenCacheAspect() throws Exception {
      String initialCache =
          """
          {
            "Account": {
              "uid.utid-login.microsoftonline.com-consumers": {
                "home_account_id": "uid.utid",
                "environment": "login.microsoftonline.com",
                "realm": "consumers",
                "local_account_id": "uid",
                "username": "user@example.com",
                "authority_type": "MSSTS"
              }
            },
            "AccessToken": {},
            "RefreshToken": {},
            "IdToken": {},
            "AppMetadata": {}
          }
          """;
      AtomicReference<OutlookToken> stored =
          new AtomicReference<>(new OutlookToken(1L, initialCache));
      OutlookTokenRepository repository = mock(OutlookTokenRepository.class);
      when(repository.findById(1L)).thenAnswer(inv -> java.util.Optional.ofNullable(stored.get()));
      when(repository.save(any()))
          .thenAnswer(inv -> {
            OutlookToken saved = inv.getArgument(0);
            stored.set(saved);
            return saved;
          });
      TokenCacheCrypto crypto = mock(TokenCacheCrypto.class);
      when(crypto.decrypt(anyString())).thenAnswer(inv -> inv.getArgument(0));
      when(crypto.encrypt(anyString())).thenAnswer(inv -> inv.getArgument(0));

      MsalClient adapter = MsalTokenService.buildClient(repository, PROPERTIES, crypto);
      Set<IAccount> before = adapter.accounts();
      assertThat(before).hasSize(1);

      adapter.removeAccount(before.iterator().next());

      assertThat(adapter.accounts()).isEmpty();
      assertThat(stored.get().getCacheData()).doesNotContain("user@example.com");
    }
  }
}
