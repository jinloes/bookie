import React from 'react';
import {
  ActionIcon,
  Alert,
  Button,
  Group,
  NumberInput,
  Select,
  Stack,
  Text,
  TextInput,
  Tooltip,
} from '@mantine/core';
import { IconAlertCircle, IconCheck, IconPlus, IconRefresh } from '@tabler/icons-react';
import { EMAIL_TYPE, PENDING_STATUS } from '../../constants.js';
import { neutralCategoryOptions } from '../../utils/pendingItemUtils.js';

export function PendingItemForm({
  item,
  form,
  setForm,
  direction,
  isIncome,
  activities,
  payers,
  compatibleCategories,
  error,
  retrying,
  onRetryParse,
  creatingPayer,
  onCreatePayer,
  saving,
  onSave,
  onReset,
}) {
  const selectedActivity =
    activities.find((activity) => String(activity.id) === String(form?.activityId)) ?? null;

  return (
    <div>
      {item.state === PENDING_STATUS.FAILED && (
        <Alert icon={<IconAlertCircle size={14} />} color="red">
          <Group justify="space-between" align="center" wrap="wrap" gap="xs">
            <Text size="xs">{item.errorMessage || 'Parsing failed'}</Text>
            <Button
              size="xs"
              variant="default"
              loading={retrying}
              leftSection={<IconRefresh size={12} />}
              onClick={onRetryParse}
            >
              Retry Parse
            </Button>
          </Group>
        </Alert>
      )}

      {item.state === PENDING_STATUS.READY && form && (
        <Stack gap="sm" className="review-form">
          <Text size="sm" fw={600}>
            {isIncome ? 'Proposed income' : 'Proposed expense'}
          </Text>
          {error && (
            <Alert icon={<IconAlertCircle size={14} />} color="red" p="xs">
              {error}
            </Alert>
          )}
          {item.classificationAmbiguous && (
            <Alert icon={<IconAlertCircle size={14} />} color="yellow" p="xs">
              Classification needs review. Confirm direction, activity, and category before saving.
            </Alert>
          )}
          {(form.amount === 0 || form.amount === '') && (
            <Alert icon={<IconAlertCircle size={14} />} color="yellow" p="xs">
              {isIncome
                ? 'Amount could not be extracted — the receipt may be in a PDF attachment. Please enter it manually.'
                : 'Amount could not be extracted — the bill may be in a PDF attachment. Please enter it manually.'}
            </Alert>
          )}
          {!form.date && (
            <Alert icon={<IconAlertCircle size={14} />} color="yellow" p="xs">
              Date could not be extracted. Please enter the receipt/invoice date before saving.
            </Alert>
          )}
          <Group grow align="flex-start">
            <Select
              label="Direction"
              aria-label="Transaction direction"
              withAsterisk
              value={direction}
              onChange={(value) =>
                setForm((current) => ({
                  ...current,
                  direction: value ?? EMAIL_TYPE.EXPENSE,
                  categoryId: null,
                }))
              }
              data={[
                { value: EMAIL_TYPE.INCOME, label: 'Income' },
                { value: EMAIL_TYPE.EXPENSE, label: 'Expense' },
              ]}
              size="sm"
            />
            <NumberInput
              label="Amount"
              value={form.amount}
              onChange={(val) => setForm((f) => ({ ...f, amount: val }))}
              min={0}
              decimalScale={2}
              prefix="$"
              size="sm"
            />
          </Group>
          <TextInput
            label="Description"
            value={form.description}
            onChange={(e) => setForm((f) => ({ ...f, description: e.target.value }))}
            size="sm"
          />
          <Group grow>
            <TextInput
              label="Date"
              type="date"
              value={form.date}
              onChange={(e) => setForm((f) => ({ ...f, date: e.target.value }))}
              size="sm"
            />
            {isIncome && (
              <TextInput
                label="Source"
                value={form.source ?? ''}
                onChange={(e) => setForm((f) => ({ ...f, source: e.target.value }))}
                size="sm"
              />
            )}
          </Group>
          <Group grow>
            <Select
              label="Activity"
              withAsterisk
              searchable
              value={form.activityId ? String(form.activityId) : null}
              onChange={(val) => {
                const activity = activities.find(
                  (candidate) => String(candidate.id) === String(val)
                );
                setForm((current) => ({
                  ...current,
                  activityId: val ? Number(val) : null,
                  propertyId: activity?.property?.id ?? null,
                  categoryId: null,
                }));
              }}
              data={activities
                .filter((activity) => activity.active)
                .map((activity) => ({ value: String(activity.id), label: activity.name }))}
              placeholder="Select activity"
              size="sm"
            />
            <Select
              label="Category"
              aria-label="Transaction category"
              withAsterisk
              searchable
              value={form.categoryId ? String(form.categoryId) : null}
              onChange={(val) =>
                setForm((current) => ({
                  ...current,
                  categoryId: val ? Number(val) : null,
                }))
              }
              data={neutralCategoryOptions(compatibleCategories)}
              placeholder={form.activityId ? 'Select category' : 'Select an activity first'}
              disabled={!form.activityId}
              size="sm"
            />
          </Group>
          <Group grow>
            <TextInput
              label="Owner"
              value={selectedActivity?.owner?.name ?? ''}
              readOnly
              description="Derived from activity"
            />
            {selectedActivity?.property && (
              <TextInput
                label="Rental property"
                value={selectedActivity.property.name}
                readOnly
                description="Derived from activity"
              />
            )}
          </Group>
          {!isIncome && (
            <Group>
              <Group gap="xs" align="flex-end" style={{ flex: 1 }}>
                <Select
                  label="Counterparty"
                  style={{ flex: 1 }}
                  value={form.payerId ? String(form.payerId) : null}
                  onChange={(val) => setForm((f) => ({ ...f, payerId: val ? Number(val) : null }))}
                  data={payers.map((p) => ({ value: String(p.id), label: p.name }))}
                  clearable
                  clearButtonProps={{ 'aria-label': 'Clear counterparty' }}
                  searchable
                  placeholder={
                    form.suggestedPayerName
                      ? `No match found for "${form.suggestedPayerName}"`
                      : '— None —'
                  }
                  size="sm"
                />
                {!form.payerId && form.suggestedPayerName && (
                  <Tooltip label={`Create payer "${form.suggestedPayerName}"`}>
                    <ActionIcon
                      variant="default"
                      size="md"
                      loading={creatingPayer}
                      onClick={onCreatePayer}
                      aria-label={`Create payer ${form.suggestedPayerName}`}
                    >
                      <IconPlus size={14} />
                    </ActionIcon>
                  </Tooltip>
                )}
              </Group>
            </Group>
          )}
          <Group>
            <Button
              size="xs"
              leftSection={<IconCheck size={14} />}
              loading={saving}
              disabled={
                !form.amount ||
                !form.description?.trim() ||
                !form.date ||
                !form.activityId ||
                !form.categoryId
              }
              onClick={onSave}
            >
              {isIncome ? 'Save Income' : 'Save Expense'}
            </Button>
            <Button size="xs" variant="subtle" color="gray" disabled={saving} onClick={onReset}>
              Reset
            </Button>
          </Group>
        </Stack>
      )}
    </div>
  );
}
