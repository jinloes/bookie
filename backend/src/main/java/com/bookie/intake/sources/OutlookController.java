package com.bookie.intake.sources;

import com.bookie.intake.sources.OutlookService.FolderInfo;
import com.bookie.integrations.outlook.OutlookAuthorization;
import io.swagger.v3.oas.annotations.Hidden;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletResponse;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Year;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.HtmlUtils;
import org.springframework.web.util.JavaScriptUtils;

@Slf4j
@RestController
@RequestMapping("/api/outlook")
@RequiredArgsConstructor
public class OutlookController {

  // OAuth 2.0 error codes are snake_case ASCII; anything else is replaced rather than reflected.
  private static final Pattern OAUTH_ERROR_CODE = Pattern.compile("^[a-z0-9_]{1,64}$");

  private final Clock clock;

  private final OutlookService outlookService;
  private final OutlookAuthorization outlookAuthorization;
  private final OutlookEmailIntakeService outlookEmailIntakeService;

  @Operation(operationId = "connectOutlook")
  @ApiResponse(responseCode = "302", description = "Redirects to Microsoft OAuth")
  @GetMapping("/connect")
  public ResponseEntity<Void> connect(
      @RequestParam(name = "client", required = false) String client,
      @RequestParam(name = "includeWholeDriveRead", defaultValue = "false")
          boolean includeWholeDriveRead) {
    String authUrl =
        outlookAuthorization.getAuthorizationUrl("desktop".equals(client), includeWholeDriveRead);
    return ResponseEntity.status(HttpStatus.FOUND).location(URI.create(authUrl)).build();
  }

  @Operation(operationId = "outlookCallback")
  @GetMapping("/callback")
  @ResponseBody
  public String callback(
      HttpServletResponse response,
      @RequestParam(required = false) String code,
      @RequestParam(required = false) String state,
      @RequestParam(required = false) String error,
      @RequestParam(value = "error_description", required = false) String errorDescription) {
    response.setContentType("text/html; charset=UTF-8");

    if (error != null) {
      boolean stateMatched = outlookAuthorization.validateState(state);
      boolean desktop =
          stateMatched
              ? outlookAuthorization.consumeDesktopClientFlag()
              : outlookAuthorization.isDesktopClient();
      log.error("Outlook authorization failed: {} - {}", error, errorDescription);
      String safeError = OAUTH_ERROR_CODE.matcher(error).matches() ? error : "authorization_failed";
      if (desktop) {
        return desktopStatusHtml(
            "Outlook Authorization Failed",
            "Microsoft returned error code: " + safeError + ". Return to Bookie to try again.");
      }
      return redirectHtml(
          "http://localhost:5173/?outlookError="
              + URLEncoder.encode(safeError, StandardCharsets.UTF_8));
    }
    if (!outlookAuthorization.validateState(state)) {
      log.warn("OAuth2 state mismatch — possible CSRF attempt");
      if (outlookAuthorization.isDesktopClient()) {
        return desktopStatusHtml(
            "Outlook Authorization Failed",
            "Authorization state did not match. Return to Bookie and start Connect Outlook again.");
      }
      return redirectHtml("http://localhost:5173/?outlookError=state_mismatch");
    }
    boolean desktop = outlookAuthorization.consumeDesktopClientFlag();
    if (StringUtils.isBlank(code)) {
      log.warn("Outlook callback missing authorization code");
      if (desktop) {
        return desktopStatusHtml(
            "Outlook Authorization Failed",
            "No authorization code was returned. Return to Bookie and try again.");
      }
      return redirectHtml("http://localhost:5173/?outlookError=missing_code");
    }
    outlookAuthorization.handleCallback(code);
    if (desktop) {
      return desktopStatusHtml(
          "Outlook Connected",
          "Authorization succeeded. You can close this browser tab and return to Bookie.");
    }
    return redirectHtml("http://localhost:5173/settings");
  }

  @Hidden
  @PostMapping(path = "/callback", consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
  @ResponseBody
  public String callbackFormPost(
      HttpServletResponse response,
      @RequestParam(required = false) String code,
      @RequestParam(required = false) String state,
      @RequestParam(required = false) String error,
      @RequestParam(value = "error_description", required = false) String errorDescription) {
    return callback(response, code, state, error, errorDescription);
  }

  static String desktopStatusHtml(String title, String message) {
    return """
    <!DOCTYPE html>
    <html>
      <head>
        <meta charset="utf-8">
        <title>%s</title>
      </head>
      <body style="font-family: system-ui, sans-serif; max-width: 480px; margin: 4rem auto; padding: 0 1rem;">
        <h2>%s</h2>
        <p>%s</p>
      </body>
    </html>
    """
        .formatted(
            HtmlUtils.htmlEscape(title),
            HtmlUtils.htmlEscape(title),
            HtmlUtils.htmlEscape(message));
  }

  static String redirectHtml(String path) {
    return """
    <!DOCTYPE html>
    <html>
      <head>
        <meta charset="utf-8">
        <meta http-equiv="refresh" content="0; url=%s">
        <title>Redirecting...</title>
      </head>
      <body>
        <p>Redirecting to <a href="%s">Bookie Settings</a>...</p>
        <script>
          window.location.href = '%s';
        </script>
      </body>
    </html>
    """
        .formatted(
            HtmlUtils.htmlEscape(path),
            HtmlUtils.htmlEscape(path),
            JavaScriptUtils.javaScriptEscape(path));
  }

  @Operation(operationId = "getOutlookStatus")
  @GetMapping("/status")
  public Map<String, Boolean> status() {
    boolean connected = outlookAuthorization.isConnected();
    boolean hasWholeDriveRead = connected && outlookAuthorization.hasWholeDriveRead();
    if (connected && !hasWholeDriveRead) {
      connected = outlookAuthorization.isConnected();
    }
    return Map.of("connected", connected, "hasWholeDriveRead", hasWholeDriveRead);
  }

  @Operation(operationId = "getOutlookRentalEmails")
  @GetMapping("/emails/rental")
  public OutlookEmailsPage getRentalEmails(
      @RequestParam(defaultValue = "0") int page, @RequestParam(required = false) Integer year) {
    return outlookService.getRentalEmails(page, year != null ? year : Year.now(clock).getValue());
  }

  @Operation(operationId = "getOutlookEmailContent")
  @GetMapping("/emails/{messageId}/content")
  public OutlookService.MessageContent getEmailContent(@PathVariable String messageId) {
    return outlookService.fetchMessageBody(messageId);
  }

  @Operation(operationId = "getOutlookAvailableFolders")
  @GetMapping("/folders/available")
  public List<FolderInfo> getAvailableFolders() {
    return outlookService.getAvailableFolders();
  }

  @Operation(operationId = "getOutlookFolderSettings")
  @GetMapping("/settings/folders")
  public List<FolderSetting> getConfiguredFolderSettings() {
    return outlookService.getConfiguredFolderSettings();
  }

  @Operation(operationId = "updateOutlookFolderSettings")
  @PutMapping("/settings/folders")
  public List<FolderSetting> updateConfiguredFolderSettings(
      @RequestBody Map<String, List<FolderSetting>> body) {
    List<FolderSetting> folderSettings = body.getOrDefault("folderSettings", List.of());
    outlookService.updateConfiguredFolderSettings(folderSettings);
    return folderSettings;
  }

  @Operation(operationId = "getOutlookMoveSettings")
  @GetMapping("/settings/move")
  public OutlookService.MoveSettings getMoveSettings() {
    return outlookService.getMoveSettings();
  }

  @Operation(operationId = "updateOutlookMoveSettings")
  @PutMapping("/settings/move")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void updateMoveSettings(@RequestBody Map<String, Object> body) {
    boolean enabled = Boolean.TRUE.equals(body.get("enabled"));
    String folderId = (String) body.get("folderId");
    outlookService.updateMoveSettings(enabled, folderId);
  }

  @Operation(operationId = "parseOutlookEmail")
  @PostMapping("/emails/{messageId}/parse")
  public Map<String, Object> parseEmail(
      @PathVariable String messageId, @RequestBody ParseEmailRequest request) {
    var result = outlookEmailIntakeService.queue(messageId, request.activityId());
    var first = result.first();
    return Map.of(
        "id", first.getId(),
        "state", first.getState().name(),
        "count", result.items().size(),
        "ids", result.ids());
  }
}
