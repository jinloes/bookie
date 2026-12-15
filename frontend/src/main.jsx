import React from 'react';
import ReactDOM from 'react-dom/client';
import { Badge, Button, Card, MantineProvider, Table, Tabs, createTheme } from '@mantine/core';
import { ModalsProvider } from '@mantine/modals';
import { Notifications } from '@mantine/notifications';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import '@fontsource/ibm-plex-sans/400.css';
import '@fontsource/ibm-plex-sans/500.css';
import '@fontsource/ibm-plex-sans/600.css';
import '@fontsource/ibm-plex-sans/700.css';
import '@fontsource/ibm-plex-mono/400.css';
import '@fontsource/ibm-plex-mono/500.css';
import '@fontsource/ibm-plex-mono/600.css';
import '@mantine/core/styles.css';
import '@mantine/notifications/styles.css';
import './index.css';
import App from './App.jsx';
import { COLORS, FONTS, PINE_COLORS } from './designTokens.js';

if (import.meta.env.DEV) {
  import('@axe-core/react').then(({ default: axe }) => axe(React, ReactDOM, 1000)).catch(() => {});
}

const theme = createTheme({
  primaryColor: 'pine',
  primaryShade: { light: 7, dark: 5 },
  autoContrast: true,
  colors: {
    pine: PINE_COLORS,
  },
  fontFamily: FONTS.SANS,
  fontFamilyMonospace: FONTS.MONO,
  headings: {
    fontFamily: FONTS.SANS,
    fontWeight: '600',
    sizes: {
      h2: { fontSize: '1.375rem' },
      h3: { fontSize: '1.125rem' },
    },
  },
  defaultRadius: 'sm',
  components: {
    Card: Card.extend({
      defaultProps: {
        radius: 'sm',
      },
      styles: {
        root: {
          backgroundColor: COLORS.SURFACE,
          borderColor: COLORS.BORDER,
        },
      },
    }),
    Badge: Badge.extend({
      styles: {
        root: {
          textTransform: 'none',
          letterSpacing: '0',
          fontWeight: 500,
        },
      },
    }),
    Button: Button.extend({
      classNames: (_theme, { color, variant = 'filled' }) => ({
        root: variant === 'filled' && (!color || color === 'pine') ? 'bookie-primary' : '',
      }),
      styles: {
        root: {
          fontWeight: 500,
          transition:
            'background-color 140ms cubic-bezier(0.2, 0, 0, 1), transform 120ms cubic-bezier(0.2, 0, 0, 1)',
        },
      },
    }),
    Tabs: Tabs.extend({
      styles: {
        list: {
          borderBottomColor: COLORS.BORDER,
        },
        tab: {
          transition:
            'color 140ms cubic-bezier(0.2, 0, 0, 1), border-color 140ms cubic-bezier(0.2, 0, 0, 1)',
        },
      },
    }),
    Table: Table.extend({
      defaultProps: {
        highlightOnHover: false,
      },
      styles: {
        th: {
          textTransform: 'none',
          letterSpacing: '0',
          fontSize: '0.75rem',
          fontWeight: 600,
          color: COLORS.TEXT_MUTED,
          backgroundColor: COLORS.SURFACE,
          paddingTop: 10,
          paddingBottom: 10,
          whiteSpace: 'nowrap',
          borderBottom: `1px solid ${COLORS.BORDER}`,
        },
        td: {
          fontSize: '0.84375rem',
          verticalAlign: 'middle',
          borderBottom: `1px solid ${COLORS.BORDER_SUBTLE}`,
          paddingTop: 10,
          paddingBottom: 10,
        },
      },
    }),
  },
});

const queryClient = new QueryClient({
  defaultOptions: {
    queries: {
      // Stale for 5 minutes. Data refetches on tab focus or when explicitly invalidated.
      // Prevents stale data across devices but still reduces unnecessary network requests.
      staleTime: 5 * 60 * 1000,
      retry: 1,
      // Refetch when tab is refocused (important for multi-tab/multi-device scenarios)
      refetchOnWindowFocus: true,
      // Keep previous data while refetching (smoother UX)
      gcTime: 10 * 60 * 1000,
    },
  },
});

ReactDOM.createRoot(document.getElementById('root')).render(
  <React.StrictMode>
    <QueryClientProvider client={queryClient}>
      <MantineProvider theme={theme} defaultColorScheme="auto">
        <Notifications />
        <ModalsProvider>
          <App />
        </ModalsProvider>
      </MantineProvider>
    </QueryClientProvider>
  </React.StrictMode>
);
