package com.bookie.intake.sources;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bookie.intake.domain.InboxItem;
import com.bookie.intake.domain.InboxState;
import com.bookie.integrations.outlook.OutlookAuthorization;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.server.ResponseStatusException;

@WebMvcTest(OutlookController.class)
@Import(OutlookControllerTest.FixedClockConfiguration.class)
class OutlookControllerTest {

  @Autowired private MockMvc mockMvc;

  @MockitoBean private OutlookService outlookService;
  @MockitoBean private OutlookAuthorization outlookAuthorization;
  @MockitoBean private OutlookEmailIntakeService outlookEmailIntakeService;

  @TestConfiguration
  static class FixedClockConfiguration {

    @Bean
    Clock fixedClock() {
      return Clock.fixed(Instant.parse("2026-09-22T19:00:00Z"), ZoneOffset.UTC);
    }
  }

  @Nested
  class RentalEmails {

    @Test
    void usesTheClockYearWhenTheYearParameterIsOmitted() throws Exception {
      when(outlookService.getRentalEmails(0, 2026))
          .thenReturn(new OutlookEmailsPage(List.of(), 0, false));

      mockMvc.perform(get("/api/outlook/emails/rental")).andExpect(status().isOk());

      verify(outlookService).getRentalEmails(0, 2026);
    }
  }

  @Nested
  class Connect {

    @Test
    void redirectsToAuthorizationUrlAndForwardsDesktopAndWholeDriveReadFlags() throws Exception {
      when(outlookAuthorization.getAuthorizationUrl(false, false))
          .thenReturn("https://login.microsoftonline.com/oauth2/authorize?state=browser");
      when(outlookAuthorization.getAuthorizationUrl(true, true))
          .thenReturn("https://login.microsoftonline.com/oauth2/authorize?state=desktop-read");

      mockMvc
          .perform(get("/api/outlook/connect"))
          .andExpect(status().isFound())
          .andExpect(
              org.springframework.test.web.servlet.result.MockMvcResultMatchers.header()
                  .string(
                      "Location",
                      "https://login.microsoftonline.com/oauth2/authorize?state=browser"));

      mockMvc
          .perform(
              get("/api/outlook/connect")
                  .param("client", "desktop")
                  .param("includeWholeDriveRead", "true"))
          .andExpect(status().isFound())
          .andExpect(
              org.springframework.test.web.servlet.result.MockMvcResultMatchers.header()
                  .string(
                      "Location",
                      "https://login.microsoftonline.com/oauth2/authorize?state=desktop-read"));
    }
  }

  @Nested
  class Status {

    @Test
    void reportsConnectionAndWholeDriveReadCapability() throws Exception {
      when(outlookAuthorization.isConnected()).thenReturn(true);
      when(outlookAuthorization.hasWholeDriveRead()).thenReturn(true);

      mockMvc
          .perform(get("/api/outlook/status"))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.connected").value(true))
          .andExpect(jsonPath("$.hasWholeDriveRead").value(true));
    }

    @Test
    void reportsDisconnectedWithoutCheckingWholeDriveRead() throws Exception {
      when(outlookAuthorization.isConnected()).thenReturn(false);

      mockMvc
          .perform(get("/api/outlook/status"))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.connected").value(false))
          .andExpect(jsonPath("$.hasWholeDriveRead").value(false));

      verify(outlookAuthorization, never()).hasWholeDriveRead();
    }

    @Test
    void keepsConnectedTrueForAppFolderOnlyConsent() throws Exception {
      when(outlookAuthorization.isConnected()).thenReturn(true, true);
      when(outlookAuthorization.hasWholeDriveRead()).thenReturn(false);

      mockMvc
          .perform(get("/api/outlook/status"))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.connected").value(true))
          .andExpect(jsonPath("$.hasWholeDriveRead").value(false));
    }

    @Test
    void reportsDisconnectedWhenWholeDriveReadCheckInvalidatesStaleSession() throws Exception {
      when(outlookAuthorization.isConnected()).thenReturn(true, false);
      when(outlookAuthorization.hasWholeDriveRead()).thenReturn(false);

      mockMvc
          .perform(get("/api/outlook/status"))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.connected").value(false))
          .andExpect(jsonPath("$.hasWholeDriveRead").value(false));
    }
  }

  @Nested
  class Callback {

    @Test
    void returnsSelfContainedStatusPageForDesktopCallbackWithoutViteRedirect() throws Exception {
      when(outlookAuthorization.consumeDesktopClientFlag()).thenReturn(true);
      when(outlookAuthorization.validateState("desktop-state")).thenReturn(true);

      String body =
          mockMvc
              .perform(
                  get("/api/outlook/callback")
                      .param("code", "desktop-auth-code")
                      .param("state", "desktop-state"))
              .andExpect(status().isOk())
              .andExpect(content().contentType("text/html;charset=UTF-8"))
              .andReturn()
              .getResponse()
              .getContentAsString();

      assertThat(body).contains("Outlook Connected").doesNotContain("localhost:5173");
      verify(outlookAuthorization).handleCallback("desktop-auth-code");
    }

    @Test
    void returnsSelfContainedErrorPagesForDesktopFailures() throws Exception {
      when(outlookAuthorization.validateState("desktop-err-state")).thenReturn(true);
      when(outlookAuthorization.consumeDesktopClientFlag()).thenReturn(true);
      when(outlookAuthorization.isDesktopClient()).thenReturn(true);
      when(outlookAuthorization.validateState("bad-state")).thenReturn(false);

      String matchedErrorBody =
          mockMvc
              .perform(
                  get("/api/outlook/callback")
                      .param("error", "access_denied")
                      .param("state", "desktop-err-state"))
              .andExpect(status().isOk())
              .andReturn()
              .getResponse()
              .getContentAsString();
      assertThat(matchedErrorBody).contains("access_denied").doesNotContain("localhost:5173");

      String unmatchedErrorBody =
          mockMvc
              .perform(get("/api/outlook/callback").param("error", "access_denied"))
              .andExpect(status().isOk())
              .andReturn()
              .getResponse()
              .getContentAsString();
      assertThat(unmatchedErrorBody).contains("access_denied").doesNotContain("localhost:5173");

      String mismatchBody =
          mockMvc
              .perform(
                  get("/api/outlook/callback")
                      .param("code", "auth-code")
                      .param("state", "bad-state"))
              .andExpect(status().isOk())
              .andReturn()
              .getResponse()
              .getContentAsString();
      assertThat(mismatchBody).contains("state did not match").doesNotContain("localhost:5173");
    }

    @Test
    void returnsMissingCodeErrorWithoutInvokingTokenExchangeWhenCodeIsBlank() throws Exception {
      when(outlookAuthorization.validateState("browser-blank")).thenReturn(true);
      when(outlookAuthorization.consumeDesktopClientFlag()).thenReturn(false, true);
      when(outlookAuthorization.validateState("desktop-blank")).thenReturn(true);

      mockMvc
          .perform(get("/api/outlook/callback").param("state", "browser-blank"))
          .andExpect(status().isOk())
          .andExpect(
              content()
                  .string(
                      org.hamcrest.Matchers.containsString(
                          "localhost:5173/?outlookError=missing_code")));

      String desktopBlankBody =
          mockMvc
              .perform(
                  get("/api/outlook/callback").param("code", "   ").param("state", "desktop-blank"))
              .andExpect(status().isOk())
              .andReturn()
              .getResponse()
              .getContentAsString();
      assertThat(desktopBlankBody)
          .contains("No authorization code was returned")
          .doesNotContain("localhost:5173");

      verify(outlookAuthorization, never()).handleCallback(any());
    }

    @Test
    void returnsHtmlWithRedirectToSettingsOnSuccessWhenStateIsValid() throws Exception {
      when(outlookAuthorization.validateState("valid-state")).thenReturn(true);

      mockMvc
          .perform(
              get("/api/outlook/callback").param("code", "auth-code").param("state", "valid-state"))
          .andExpect(status().isOk())
          .andExpect(content().contentType("text/html;charset=UTF-8"))
          .andExpect(
              content().string(org.hamcrest.Matchers.containsString("localhost:5173/settings")))
          .andExpect(
              content()
                  .string(org.hamcrest.Matchers.containsString("meta http-equiv=\"refresh\"")));

      verify(outlookAuthorization).handleCallback("auth-code");
    }

    @Test
    void returnsHtmlWithErrorRedirectWhenErrorParamPresent() throws Exception {
      mockMvc
          .perform(
              get("/api/outlook/callback")
                  .param("error", "access_denied")
                  .param("error_description", "user denied"))
          .andExpect(status().isOk())
          .andExpect(content().contentType("text/html;charset=UTF-8"))
          .andExpect(
              content()
                  .string(
                      org.hamcrest.Matchers.containsString(
                          "localhost:5173/?outlookError=access_denied")))
          .andExpect(
              content().string(org.hamcrest.Matchers.containsString("window.location.href")));
    }

    @Test
    void returnsHtmlWithStateMismatchErrorWhenStateIsInvalid() throws Exception {
      when(outlookAuthorization.validateState("bad-state")).thenReturn(false);

      mockMvc
          .perform(
              get("/api/outlook/callback").param("code", "auth-code").param("state", "bad-state"))
          .andExpect(status().isOk())
          .andExpect(content().contentType("text/html;charset=UTF-8"))
          .andExpect(
              content()
                  .string(
                      org.hamcrest.Matchers.containsString(
                          "localhost:5173/?outlookError=state_mismatch")));
    }

    @Test
    void replacesUnrecognizedErrorCodeInsteadOfReflectingIt() throws Exception {
      String body =
          mockMvc
              .perform(get("/api/outlook/callback").param("error", "'\"><script>alert(1)</script>"))
              .andExpect(status().isOk())
              .andReturn()
              .getResponse()
              .getContentAsString();

      assertThat(body)
          .contains("localhost:5173/?outlookError=authorization_failed")
          .doesNotContain("<script>alert")
          .doesNotContain("\"><")
          .doesNotContain("'\"");
    }

    @Test
    void acceptsCrossOriginFormPostFromMicrosoftAndOpaqueNullOrigin() throws Exception {
      when(outlookAuthorization.validateState("form-state")).thenReturn(true);
      when(outlookAuthorization.consumeDesktopClientFlag()).thenReturn(false, true);
      when(outlookAuthorization.validateState("desktop-form-state")).thenReturn(true);

      mockMvc
          .perform(
              post("/api/outlook/callback")
                  .header("Origin", "https://login.live.com")
                  .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                  .param("code", "form-auth-code")
                  .param("state", "form-state"))
          .andExpect(status().isOk())
          .andExpect(content().contentType("text/html;charset=UTF-8"))
          .andExpect(
              content().string(org.hamcrest.Matchers.containsString("localhost:5173/settings")));

      verify(outlookAuthorization).handleCallback("form-auth-code");

      String desktopBody =
          mockMvc
              .perform(
                  post("/api/outlook/callback")
                      .header("Origin", "null")
                      .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                      .param("code", "desktop-form-code")
                      .param("state", "desktop-form-state"))
              .andExpect(status().isOk())
              .andExpect(content().contentType("text/html;charset=UTF-8"))
              .andReturn()
              .getResponse()
              .getContentAsString();

      assertThat(desktopBody).contains("Outlook Connected").doesNotContain("localhost:5173");
      verify(outlookAuthorization).handleCallback("desktop-form-code");
    }

    @Test
    void rejectsNonFormUrlencodedPostToCallback() throws Exception {
      mockMvc
          .perform(
              post("/api/outlook/callback")
                  .header("Origin", "https://login.live.com")
                  .contentType(MediaType.APPLICATION_JSON)
                  .content("{}"))
          .andExpect(status().isUnsupportedMediaType());
    }
  }

  @Nested
  class RedirectHtml {

    @Test
    void escapesPathForHtmlAndJavaScriptContexts() {
      String html = OutlookController.redirectHtml("x'\"<>");

      assertThat(html)
          .contains("url=x&#39;&quot;&lt;&gt;\"")
          .contains("href=\"x&#39;&quot;&lt;&gt;\"")
          .contains("window.location.href = 'x\\'\\\"\\u003C\\u003E';")
          .doesNotContain("x'\"<>");
    }
  }

  @Nested
  class EmailContent {

    @Test
    void returnsOriginalEmailContent() throws Exception {
      when(outlookService.fetchMessageBody("msg-123"))
          .thenReturn(new OutlookService.MessageContent("Water Bill", "Body text", "2026-06-03"));

      mockMvc
          .perform(get("/api/outlook/emails/msg-123/content"))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.subject").value("Water Bill"))
          .andExpect(jsonPath("$.body").value("Body text"))
          .andExpect(jsonPath("$.receivedDate").value("2026-06-03"));

      verify(outlookService).fetchMessageBody("msg-123");
    }

    @Nested
    class ParseEmail {

      @Test
      void forwardsExplicitActivityContextAndReturnsTheQueuedInboxItems() throws Exception {
        when(outlookEmailIntakeService.queue("msg-pay", 42L))
            .thenReturn(
                new OutlookEmailIntakeService.QueueResult(
                    List.of(item(117L), item(118L), item(119L)), 3));

        mockMvc
            .perform(
                post("/api/outlook/emails/msg-pay/parse")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        """
                        {"subject":"Synthetic pay advice","activityId":42}
                        """))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.id").value(117))
            .andExpect(jsonPath("$.state").value("QUEUED"))
            .andExpect(jsonPath("$.count").value(3))
            .andExpect(jsonPath("$.ids[0]").value(117))
            .andExpect(jsonPath("$.ids[1]").value(118))
            .andExpect(jsonPath("$.ids[2]").value(119));

        verify(outlookEmailIntakeService).queue("msg-pay", 42L);
      }

      @Test
      void conflictsWhenEveryAttachmentIsAlreadyComplete() throws Exception {
        when(outlookEmailIntakeService.queue("msg-done", null))
            .thenReturn(new OutlookEmailIntakeService.QueueResult(List.of(), 0));

        mockMvc
            .perform(
                post("/api/outlook/emails/msg-done/parse")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"subject\":\"Done\"}"))
            .andExpect(status().isConflict());
      }

      private InboxItem item(Long id) {
        return InboxItem.builder().id(id).state(InboxState.QUEUED).build();
      }

      @Test
      void returnsDiscoveryErrorWithoutACompatibilityShapedSuccess() throws Exception {
        when(outlookEmailIntakeService.queue("missing-message", null))
            .thenThrow(
                new ResponseStatusException(
                    HttpStatus.NOT_FOUND, "Outlook message not found: missing-message"));

        mockMvc
            .perform(
                post("/api/outlook/emails/missing-message/parse")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        """
                        {"subject":"Missing"}
                        """))
            .andExpect(status().isNotFound());
      }
    }
  }
}
