package com.bookie.util;

/**
 * Whether a restore is blocking writes. While frozen, background sources of new writes (intake
 * kickoffs and auto-import) do nothing.
 */
public interface WriteFreezeState {

  boolean isFrozen();
}
