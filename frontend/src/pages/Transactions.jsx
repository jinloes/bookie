import React from 'react';
import { Navigate, Route, Routes, useLocation, useNavigate } from 'react-router-dom';
import { Group, Stack, Tabs, Title } from '@mantine/core';
import { IconInbox, IconReceipt, IconReceipt2, IconTrendingUp } from '@tabler/icons-react';
import { useInboxQuery } from '../hooks/usePendingQueue.js';
import Inbox from './Inbox.jsx';
import { InboxActions } from './InboxActions.jsx';
import Expenses from './Expenses.jsx';
import Incomes from './Incomes.jsx';
import Receipts from './Receipts.jsx';
import './transactions.css';

// Unifies the intake → categorize → finalize task flow (previously split across the
// separate Inbox/Expenses/Income/Receipts nav items) into one tabbed workspace so users
// don't have to bounce between unrelated sidebar sections to complete a single workflow.
const TABS = [
  { value: 'review', label: 'Review Queue', icon: IconInbox, Component: Inbox },
  { value: 'expenses', label: 'Expenses', icon: IconReceipt, Component: Expenses },
  { value: 'income', label: 'Income', icon: IconTrendingUp, Component: Incomes },
  { value: 'receipts', label: 'Receipts', icon: IconReceipt2, Component: Receipts },
];

export default function Transactions() {
  const location = useLocation();
  const navigate = useNavigate();
  const active = TABS.find((t) => location.pathname.endsWith(`/${t.value}`))?.value ?? 'review';
  const { data: inboxItems = [] } = useInboxQuery();

  return (
    <Stack gap="md" className="transactions-workspace">
      <Stack gap="xs">
        <Group justify="space-between" gap="xs">
          <Title order={2}>Transactions</Title>
          {active === 'review' && <InboxActions />}
        </Group>

        <Tabs value={active} onChange={(value) => navigate(`/transactions/${value}`)}>
          <Tabs.List aria-label="Transactions">
            {TABS.map(({ value, label, icon: Icon }) => (
              <Tabs.Tab key={value} value={value} leftSection={<Icon size={14} stroke={1.75} />}>
                {value === 'review' && inboxItems.length > 0
                  ? `${label} (${inboxItems.length})`
                  : label}
              </Tabs.Tab>
            ))}
          </Tabs.List>
        </Tabs>
      </Stack>

      <Routes>
        <Route index element={<Navigate to="review" replace />} />
        {TABS.map(({ value, Component }) => (
          <Route key={value} path={value} element={<Component />} />
        ))}
      </Routes>
    </Stack>
  );
}
