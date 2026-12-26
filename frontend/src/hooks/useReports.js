import { useQuery } from '@tanstack/react-query';
import { getCashflowReport, getTaxSummaryReport } from '../api/index.js';
import { queryKeys } from '../queryKeys.js';

export function useCashflowReport(from, to, filters = {}) {
  const ownerId = filters.ownerId ?? null;
  const activityId = filters.activityId ?? null;
  return useQuery({
    queryKey: queryKeys.cashflowReport(from, to, ownerId, activityId),
    queryFn: () => getCashflowReport(from, to, ownerId, activityId),
    enabled: Boolean(from && to),
  });
}

export function useTaxSummaryReport(profile, year, filters = {}) {
  const ownerId = filters.ownerId ?? null;
  const activityId = filters.activityId ?? null;
  return useQuery({
    queryKey: queryKeys.taxSummaryReport(profile, year, ownerId, activityId),
    queryFn: () => getTaxSummaryReport(profile, year, ownerId, activityId),
    enabled: Boolean(profile && year),
  });
}
