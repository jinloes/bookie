import React, { useState } from 'react';
import { ActionIcon, Stack, Anchor, Collapse, Group, Badge, Text } from '@mantine/core';
import { IconX } from '@tabler/icons-react';

/**
 * Renders a list of badges behind a show/hide toggle.
 *
 * @param {{
 *   items?: any[],
 *   color: string,
 *   variant?: string,
 *   getKey: (item: any) => string | number,
 *   getLabel: (item: any) => React.ReactNode,
 *   getTitle?: (item: any) => string | undefined,
 *   onRemove?: (item: any) => void,
 *   getRemoveLabel?: (item: any) => string,
 * }} props
 */
export default function CollapsibleBadges({
  items,
  color,
  variant = 'outline',
  getKey,
  getLabel,
  getTitle,
  onRemove,
  getRemoveLabel,
}) {
  const [open, setOpen] = useState(false);
  if (!items?.length)
    return (
      <Text c="dimmed" size="sm">
        —
      </Text>
    );
  return (
    <Stack gap={4}>
      <Anchor size="sm" onClick={() => setOpen((o) => !o)}>
        {open ? `Hide (${items.length})` : `Show ${items.length}`}
      </Anchor>
      <Collapse expanded={open}>
        <Group gap={4} wrap="wrap">
          {items.map((item) => {
            const label = getLabel(item);
            return (
              <Badge
                key={getKey(item)}
                variant={variant}
                color={color}
                size="sm"
                title={getTitle?.(item)}
                rightSection={
                  onRemove ? (
                    <ActionIcon
                      size={14}
                      variant="transparent"
                      color="gray"
                      onClick={() => onRemove(item)}
                      aria-label={
                        getRemoveLabel
                          ? getRemoveLabel(item)
                          : `Remove keyword ${typeof label === 'string' ? label : String(getKey(item))}`
                      }
                    >
                      <IconX size={10} />
                    </ActionIcon>
                  ) : undefined
                }
              >
                {label}
              </Badge>
            );
          })}
        </Group>
      </Collapse>
    </Stack>
  );
}
