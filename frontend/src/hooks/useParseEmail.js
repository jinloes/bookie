import { useState } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { parseEmail } from '../api/index.js';
import { getErrorMessage } from '../utils/errors.js';
import { queryKeys } from '../queryKeys.js';

/**
 * Sends an email to the Review Queue. The backend creates the inbox item before it parses in the
 * background, so the inbox is refreshed here rather than waiting for the 'inbox-updated' event,
 * which only fires once parsing finishes. The email list takes its queue state from the inbox.
 */
export function useParseEmail({ onQueued }) {
  const queryClient = useQueryClient();
  const [converting, setConverting] = useState(null);
  const [convertError, setConvertError] = useState(null);

  const handleConvert = async (email) => {
    setConverting(email.id);
    setConvertError(null);
    try {
      await parseEmail(email.id, email.subject, email.activityId ?? null);
      await queryClient.invalidateQueries({ queryKey: queryKeys.inbox });
      onQueued?.();
    } catch (err) {
      setConvertError(
        getErrorMessage(err, 'Failed to send email to the Review Queue. Please retry.')
      );
    } finally {
      setConverting(null);
    }
  };

  return {
    converting,
    convertError,
    handleConvert,
    clearConvertError: () => setConvertError(null),
  };
}
