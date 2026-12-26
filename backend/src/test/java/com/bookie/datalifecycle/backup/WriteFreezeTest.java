package com.bookie.datalifecycle.backup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class WriteFreezeTest {

  private final WriteFreeze freeze = new WriteFreeze();
  private final FilterChain chain = mock(FilterChain.class);

  private MockHttpServletResponse filter(String method, String path) throws Exception {
    MockHttpServletResponse response = new MockHttpServletResponse();
    freeze.doFilter(new MockHttpServletRequest(method, path), response, chain);
    return response;
  }

  @Nested
  class Lifecycle {

    @Test
    void onlyOneCallerCanTurnItOnUntilItIsLifted() {
      assertThat(freeze.isFrozen()).isFalse();
      assertThat(freeze.freeze()).isTrue();
      assertThat(freeze.isFrozen()).isTrue();
      assertThat(freeze.freeze()).isFalse();

      freeze.lift();

      assertThat(freeze.isFrozen()).isFalse();
      assertThat(freeze.freeze()).isTrue();
    }
  }

  @Nested
  class DoFilter {

    @Test
    void passesChangesThroughWhenNotFrozen() throws Exception {
      assertThat(filter("POST", "/api/transactions").getStatus()).isEqualTo(200);
      verify(chain).doFilter(any(), any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"GET", "HEAD", "OPTIONS"})
    void letsReadsThroughWhileFrozen(String method) throws Exception {
      freeze.freeze();

      assertThat(filter(method, "/api/transactions").getStatus()).isEqualTo(200);
      verify(chain).doFilter(any(), any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/transactions/1", "/api/backup", "/api/outlook/callback"})
    void locksEveryChangeWhileFrozen(String path) throws Exception {
      freeze.freeze();

      MockHttpServletResponse response = filter("POST", path);

      assertThat(response.getStatus()).isEqualTo(423);
      assertThat(response.getContentType()).isEqualTo("application/json");
      assertThat(response.getContentAsString()).isEqualTo(WriteFreeze.LOCKED_BODY);
      verify(chain, never()).doFilter(any(), any());
    }
  }
}
