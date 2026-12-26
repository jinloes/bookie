import React from 'react';
import { useQueryClient } from '@tanstack/react-query';
import InboxQueue from '../components/InboxQueue.jsx';
import { queryKeys } from '../queryKeys.js';

export default function Inbox() {
  const queryClient = useQueryClient();

  const handleSaved = () => {
    queryClient.invalidateQueries({ queryKey: queryKeys.transactions });
    queryClient.invalidateQueries({ queryKey: ['reports'] });
  };

  return <InboxQueue onSaved={handleSaved} />;
}
