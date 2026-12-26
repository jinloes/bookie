package com.bookie.datalifecycle.backup;

import com.bookie.util.WriteFreezeState;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Blocks changes while a backup is being restored, answering every state-changing API call with 423
 * Locked. It is not kept across restarts: a restore is one transaction, so stopping Bookie halfway
 * leaves the old data in place.
 */
@Slf4j
@Component
public class WriteFreeze extends OncePerRequestFilter implements WriteFreezeState {

  static final String LOCKED_BODY =
      """
      {"message":"Bookie is restoring a backup. Try again when it finishes."}\
      """;

  private static final Set<String> READ_METHODS = Set.of("GET", "HEAD", "OPTIONS");

  private final AtomicBoolean frozen = new AtomicBoolean();

  @Override
  public boolean isFrozen() {
    return frozen.get();
  }

  /** Turns the freeze on; returns false when it was already on. */
  boolean freeze() {
    return frozen.compareAndSet(false, true);
  }

  void lift() {
    frozen.set(false);
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
      throws ServletException, IOException {
    if (!isFrozen() || READ_METHODS.contains(request.getMethod())) {
      filterChain.doFilter(request, response);
      return;
    }
    response.setStatus(HttpStatus.LOCKED.value());
    response.setContentType(MediaType.APPLICATION_JSON_VALUE);
    response.getWriter().write(LOCKED_BODY);
  }
}
