import { useEffect, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { getOutlookStatus } from '../api/index.js';
import { queryKeys } from '../queryKeys.js';
import { useBoundedPoll } from './useBoundedPoll.js';

const APP_BOOT_AT = Date.now();
const DEFAULT_STARTUP_GRACE_MS = 12000;

/**
 * @param {{ refreshKey?: unknown, startupGraceMs?: number, awaitsWholeDriveRead?: boolean }} [options]
 *   `awaitsWholeDriveRead` rechecks on window focus until OneDrive read access is granted, because
 *   the user grants it in a browser window and then comes back.
 */
export function useOutlookStatus({
  refreshKey,
  startupGraceMs = DEFAULT_STARTUP_GRACE_MS,
  awaitsWholeDriveRead = false,
} = {}) {
  const [now, setNow] = useState(() => Date.now());
  const withinStartupGrace = now - APP_BOOT_AT < startupGraceMs;

  useEffect(() => {
    if (!withinStartupGrace) {
      return undefined;
    }
    const remaining = Math.max(0, startupGraceMs - (Date.now() - APP_BOOT_AT));
    const timer = window.setTimeout(() => setNow(Date.now()), remaining);
    return () => window.clearTimeout(timer);
  }, [startupGraceMs, withinStartupGrace]);

  const queryKey =
    refreshKey === undefined ? queryKeys.outlookStatus : [...queryKeys.outlookStatus, refreshKey];
  const bounded = useBoundedPoll({ queryKey });
  const query = useQuery({
    queryKey,
    queryFn: getOutlookStatus,
    refetchInterval: bounded((q) => (q.state.data?.connected === true ? false : 2000)),
    refetchOnWindowFocus: (q) =>
      awaitsWholeDriveRead && q.state.data?.hasWholeDriveRead !== true ? 'always' : false,
  });

  const connected = query.data?.connected === true;
  const hasResolvedBoolean = typeof query.data?.connected === 'boolean';
  const checking =
    !connected &&
    (query.isLoading ||
      query.isFetching ||
      !hasResolvedBoolean ||
      (withinStartupGrace && !query.isError));

  const status = connected ? 'connected' : checking ? 'checking' : 'disconnected';
  const hasWholeDriveRead = connected && query.data?.hasWholeDriveRead === true;

  return {
    ...query,
    connected,
    hasWholeDriveRead,
    isChecking: status === 'checking',
    isDisconnected: status === 'disconnected',
    status,
  };
}
