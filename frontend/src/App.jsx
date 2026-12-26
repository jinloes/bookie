import React, { Suspense, lazy, useEffect, useRef } from 'react';
import { BrowserRouter, Routes, Route, Navigate, useLocation, Link } from 'react-router-dom';
import {
  ActionIcon,
  Alert,
  AppShell,
  Badge,
  Box,
  Burger,
  Button,
  Center,
  Group,
  Loader,
  NavLink as MantineNavLink,
  Stack,
  Text,
  Tooltip,
  useComputedColorScheme,
  useMantineColorScheme,
} from '@mantine/core';
import { useDisclosure, useMediaQuery } from '@mantine/hooks';
import {
  IconBook2,
  IconBuilding,
  IconDatabase,
  IconFileAnalytics,
  IconHome,
  IconMail,
  IconMoon,
  IconArrowsExchange,
  IconRobot,
  IconScale,
  IconSettings,
  IconSun,
  IconUsers,
  IconBriefcase,
} from '@tabler/icons-react';
import { useQueryClient } from '@tanstack/react-query';
import { resolveApiUrl } from './api/index.js';
import { openOutlookConnect } from './utils/links.js';
import { useInboxQuery } from './hooks/usePendingQueue.js';
import { usePendingSSE } from './hooks/usePendingSSE.js';
import { useBackendHealth } from './hooks/useBackendHealth.js';
import { useOutlookStatus } from './hooks/useOutlookStatus.js';
import { PENDING_STATUS } from './constants.js';
import ErrorBoundary from './components/ErrorBoundary.jsx';
import Dashboard from './pages/Dashboard.jsx';
import { COLORS } from './designTokens.js';

const Transactions = lazy(() => import('./pages/Transactions.jsx'));
const Emails = lazy(() => import('./pages/Emails.jsx'));
const Agent = lazy(() => import('./pages/Agent.jsx'));
const Properties = lazy(() => import('./pages/Properties.jsx'));
const Payers = lazy(() => import('./pages/Payers.jsx'));
const Backup = lazy(() => import('./pages/Backup.jsx'));
const Reconciliation = lazy(() => import('./pages/Reconciliation.jsx'));
const Settings = lazy(() => import('./pages/Settings.jsx'));
const TaxReport = lazy(() => import('./pages/TaxReport.jsx'));
const Activities = lazy(() => import('./pages/Activities.jsx'));

// Update the system tray tooltip with the pending item count (Tauri only).
let tauriInvoke = null;
try {
  tauriInvoke = (await import('@tauri-apps/api/core')).invoke;
} catch {
  // Running in browser — no tray to update.
}

function useTrayBadge(count) {
  useEffect(() => {
    if (tauriInvoke) {
      tauriInvoke('update_tray_tooltip', { count }).catch(() => {});
    }
  }, [count]);
}

function TransactionsBadge() {
  const { data: inboxItems = [] } = useInboxQuery();
  const count = inboxItems.filter((item) => item.state === PENDING_STATUS.READY).length;
  useTrayBadge(count);
  return count > 0 ? (
    <Badge size="md" style={{ color: COLORS.ATTENTION, background: COLORS.SURFACE }}>
      {count}
    </Badge>
  ) : null;
}

const NAV_SECTIONS = [
  {
    key: 'main',
    label: 'Workspace',
    items: [
      { to: '/', label: 'Dashboard', icon: IconHome, end: true },
      {
        to: '/transactions',
        label: 'Transactions',
        icon: IconArrowsExchange,
        badge: <TransactionsBadge />,
      },
      { to: '/reconciliation', label: 'Reconciliation', icon: IconScale },
    ],
  },
  {
    key: 'financial',
    label: 'Intake & Tax',
    items: [
      { to: '/tax-report', label: 'Tax Report', icon: IconFileAnalytics },
      { to: '/emails', label: 'Emails', icon: IconMail },
    ],
  },
  {
    key: 'records',
    label: 'Records',
    items: [
      { to: '/properties', label: 'Properties', icon: IconBuilding },
      { to: '/activities', label: 'Activities', icon: IconBriefcase },
      { to: '/payers', label: 'Counterparties', icon: IconUsers },
    ],
  },
  {
    key: 'system',
    label: 'System',
    items: [
      { to: '/agent', label: 'Financial Assistant', icon: IconRobot },
      { to: '/backup', label: 'Backup', icon: IconDatabase },
      { to: '/settings', label: 'Settings', icon: IconSettings },
    ],
  },
];

function BrandLogo() {
  return (
    <Group gap={9}>
      <Box
        style={{
          width: 26,
          height: 26,
          background: COLORS.ACCENT,
          borderRadius: 6,
          display: 'flex',
          alignItems: 'center',
          justifyContent: 'center',
          flexShrink: 0,
        }}
      >
        <IconBook2 size={15} color="#FFFFFF" stroke={2} />
      </Box>
      <Text fw={600} size="sm" style={{ letterSpacing: '-0.02em', color: COLORS.TEXT_STRONG }}>
        Bookie
      </Text>
    </Group>
  );
}

function ColorSchemeToggle() {
  const { setColorScheme } = useMantineColorScheme();
  const computedColorScheme = useComputedColorScheme('light', { getInitialValueInEffect: true });
  const isDark = computedColorScheme === 'dark';

  return (
    <Tooltip label={isDark ? 'Switch to light mode' : 'Switch to dark mode'}>
      <ActionIcon
        variant="subtle"
        size="md"
        aria-label={isDark ? 'Switch to light mode' : 'Switch to dark mode'}
        onClick={() => setColorScheme(isDark ? 'light' : 'dark')}
        style={{ color: COLORS.TEXT_MUTED }}
      >
        {isDark ? <IconSun size={15} /> : <IconMoon size={15} />}
      </ActionIcon>
    </Tooltip>
  );
}

function NavItem({ to, label, icon: Icon, end = false, badge = null, pathname, onNavigate }) {
  const isActive = end ? pathname === to : pathname === to || pathname.startsWith(`${to}/`);
  return (
    <MantineNavLink
      component={Link}
      to={to}
      active={isActive}
      aria-current={isActive ? 'page' : undefined}
      label={label}
      leftSection={<Icon size={15} stroke={isActive ? 2 : 1.75} />}
      rightSection={badge}
      color="pine"
      variant="light"
      onClick={onNavigate}
      styles={{
        root: {
          borderRadius: 6,
          padding: '6px 10px',
          userSelect: 'none',
          backgroundColor: isActive ? COLORS.ACCENT_TINT : undefined,
          color: isActive ? COLORS.ACCENT_TEXT : COLORS.TEXT_STRONG,
          transition: 'background-color 140ms cubic-bezier(0.2, 0, 0, 1)',
        },
        label: {
          fontSize: '0.84375rem',
          fontWeight: isActive ? 600 : 400,
        },
        section: {
          color: isActive ? COLORS.ACCENT_TEXT : COLORS.TEXT_MUTED,
        },
      }}
    />
  );
}

function AppInner() {
  const location = useLocation();
  const queryClient = useQueryClient();
  const backendStatus = useBackendHealth();
  const previousBackendStatus = useRef(backendStatus);
  const outlookStatus = useOutlookStatus();
  const isMobile = useMediaQuery('(max-width: 47.99em)');
  const [mobileNavOpened, { toggle: toggleMobileNav, close: closeMobileNav }] =
    useDisclosure(false);

  useEffect(() => {
    if (previousBackendStatus.current !== 'up' && backendStatus === 'up') {
      queryClient.refetchQueries({ type: 'active' });
    }
    previousBackendStatus.current = backendStatus;
  }, [backendStatus, queryClient]);

  const isReviewQueue =
    location.pathname === '/transactions' || location.pathname.startsWith('/transactions/review');

  usePendingSSE({
    notification: {
      title: 'Item ready',
      message: 'A new item is ready to review in the Review Queue tab',
      color: 'green',
    },
    activeTab: isReviewQueue ? 'pending' : 'other',
    queryClient,
    reconnectTrigger: backendStatus === 'up' ? 'up' : null,
  });
  return (
    <AppShell
      header={{ height: 50, collapsed: !isMobile }}
      navbar={{ width: 212, breakpoint: 'sm', collapsed: { mobile: !mobileNavOpened } }}
      padding="lg"
    >
      <AppShell.Header
        px="md"
        style={{ background: COLORS.SIDEBAR_BG, borderBottom: `1px solid ${COLORS.BORDER}` }}
      >
        <Group h="100%" justify="space-between">
          <Group gap="sm">
            <Burger
              opened={mobileNavOpened}
              onClick={toggleMobileNav}
              size="sm"
              aria-label="Toggle navigation"
            />
            <BrandLogo />
          </Group>
          <ColorSchemeToggle />
        </Group>
      </AppShell.Header>

      <AppShell.Navbar
        p="sm"
        style={{
          background: COLORS.SIDEBAR_BG,
          borderRight: `1px solid ${COLORS.BORDER}`,
          overflowY: 'auto',
          display: 'flex',
          flexDirection: 'column',
        }}
      >
        <Box mb="lg" px={10} pt={6} visibleFrom="sm">
          <BrandLogo />
        </Box>

        <Stack gap={0}>
          {NAV_SECTIONS.map((section, si) => (
            <Box key={section.key} mb={si < NAV_SECTIONS.length - 1 ? 14 : 0}>
              {section.label && (
                <Text
                  px={10}
                  mb={4}
                  style={{
                    fontSize: '0.6875rem',
                    fontWeight: 600,
                    letterSpacing: '0.02em',
                    color: COLORS.TEXT_MUTED,
                  }}
                >
                  {section.label}
                </Text>
              )}
              <Stack gap={2}>
                {section.items.map((item) => (
                  <NavItem
                    key={item.to}
                    {...item}
                    pathname={location.pathname}
                    onNavigate={closeMobileNav}
                  />
                ))}
              </Stack>
            </Box>
          ))}
        </Stack>

        <Box style={{ flex: 1 }} />

        <Group
          justify="space-between"
          align="center"
          px={10}
          pt="xs"
          mt="sm"
          style={{ borderTop: `1px solid ${COLORS.BORDER}` }}
        >
          {backendStatus === 'up' ? (
            <Group gap={6} wrap="nowrap">
              <Box
                style={{
                  width: 6,
                  height: 6,
                  borderRadius: '50%',
                  background: COLORS.CREDIT,
                  flexShrink: 0,
                }}
              />
              <Text size="xs" style={{ color: COLORS.TEXT_MUTED }}>
                Connected
              </Text>
            </Group>
          ) : (
            <Badge size="xs" color={backendStatus === 'down' ? 'red' : 'gray'} variant="light">
              Backend: {backendStatus === 'unknown' ? 'checking…' : backendStatus}
            </Badge>
          )}
          <ColorSchemeToggle />
        </Group>
      </AppShell.Navbar>

      <AppShell.Main style={{ background: COLORS.CANVAS_BG }}>
        <Box maw={1440} mx="auto" className="app-content">
          {outlookStatus.isDisconnected && (
            <Alert color="orange" variant="light" mb="md">
              <Group justify="space-between" align="center" wrap="wrap">
                <Text size="sm">
                  Outlook is disconnected. Import and sync actions may fail until you reconnect.
                </Text>
                <Group gap="xs">
                  <Button size="xs" onClick={() => openOutlookConnect(resolveApiUrl)}>
                    Reconnect Outlook
                  </Button>
                  <Button size="xs" variant="default" component={Link} to="/transactions/expenses">
                    Continue Manually
                  </Button>
                </Group>
              </Group>
            </Alert>
          )}
          <Suspense
            fallback={
              <Center mih={320}>
                <Loader size="md" />
              </Center>
            }
          >
            <Routes>
              <Route path="/" element={<Dashboard />} />
              <Route path="/transactions/*" element={<Transactions />} />
              {/* Legacy paths — redirect so existing bookmarks and internal links keep working. */}
              <Route path="/inbox" element={<Navigate to="/transactions/review" replace />} />
              <Route path="/incomes" element={<Navigate to="/transactions/income" replace />} />
              <Route path="/expenses" element={<Navigate to="/transactions/expenses" replace />} />
              <Route path="/receipts" element={<Navigate to="/transactions/receipts" replace />} />
              <Route path="/reconciliation" element={<Reconciliation />} />
              <Route path="/tax-report" element={<TaxReport />} />
              <Route path="/emails" element={<Emails />} />
              <Route path="/agent" element={<Agent />} />
              <Route path="/properties" element={<Properties />} />
              <Route path="/activities" element={<Activities />} />
              <Route path="/payers" element={<Payers />} />
              <Route path="/backup" element={<Backup />} />
              <Route path="/settings" element={<Settings />} />
            </Routes>
          </Suspense>
        </Box>
      </AppShell.Main>
    </AppShell>
  );
}

export default function App() {
  return (
    <ErrorBoundary>
      <BrowserRouter>
        <AppInner />
      </BrowserRouter>
    </ErrorBoundary>
  );
}
