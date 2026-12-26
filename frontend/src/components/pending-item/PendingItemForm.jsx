import React from 'react';
import {
  ActionIcon,
  Alert,
  Input,
  NumberInput,
  SegmentedControl,
  Select,
  Stack,
  Text,
  TextInput,
  Tooltip,
} from '@mantine/core';
import { IconAlertCircle, IconPlus } from '@tabler/icons-react';
import { EMAIL_TYPE } from '../../constants.js';
import { neutralCategoryOptions } from '../../utils/pendingItemUtils.js';

const fieldId = (itemId, field) => `review-${itemId}-${field}`;

export function focusField(itemId, field) {
  document.getElementById(fieldId(itemId, field))?.focus();
}

function ownershipNote(activity) {
  const property = activity.property?.name;
  return [
    activity.owner?.name && `Owned by ${activity.owner.name}`,
    property !== activity.name && property,
  ]
    .filter(Boolean)
    .join(', ');
}

function FormAlert({ color, children }) {
  return (
    <Alert icon={<IconAlertCircle size={14} />} color={color} p="xs">
      {children}
    </Alert>
  );
}

export function PendingItemForm({
  item,
  form,
  setForm,
  isIncome,
  activity,
  activities,
  payers,
  compatibleCategories,
  problems,
  showProblems,
  error,
  creatingPayer,
  onCreatePayer,
}) {
  const needsActivity = Boolean(problems.activityId);
  const activityNote = needsActivity ? 'Needed to save' : ownershipNote(activity ?? {});
  const unread = [!(Number(form.amount) > 0) && 'amount', !form.date && 'date'].filter(Boolean);
  const categories = neutralCategoryOptions(compatibleCategories);
  if (!categories.length && item.category?.neutralCategoryId === form.categoryId) {
    // Name the proposed category while the full list loads.
    categories.push({ value: String(form.categoryId), label: item.category?.label ?? '' });
  }
  const setField = (field) => (value) => setForm((current) => ({ ...current, [field]: value }));
  const fieldProps = (field) => ({
    id: fieldId(item.id, field),
    error: showProblems ? problems[field] : undefined,
  });

  return (
    <Stack gap="sm" className="review-form">
      {error && <FormAlert color="red">{error}</FormAlert>}
      {item.classificationAmbiguous && !needsActivity && (
        <FormAlert color="yellow">
          Classification needs review. Confirm direction, activity, and category before saving.
        </FormAlert>
      )}
      {unread.length > 0 && (
        <FormAlert color="yellow">
          The {unread.join(' and ')} could not be read. Check the original or its attachment, then
          enter {unread.length > 1 ? 'them' : 'it'} yourself.
        </FormAlert>
      )}
      <div className="review-fields">
        <Input.Wrapper label="Direction" labelElement="div" data-third>
          <SegmentedControl
            fullWidth
            aria-label="Transaction direction"
            value={form.direction}
            onChange={(direction) =>
              setForm((current) => ({ ...current, direction, categoryId: null }))
            }
            data={[
              { value: EMAIL_TYPE.EXPENSE, label: 'Expense' },
              { value: EMAIL_TYPE.INCOME, label: 'Income' },
            ]}
          />
        </Input.Wrapper>
        <NumberInput
          label="Amount"
          {...fieldProps('amount')}
          value={form.amount}
          onChange={setField('amount')}
          min={0}
          decimalScale={2}
          fixedDecimalScale
          thousandSeparator=","
          prefix="$"
          hideControls
          classNames={{ input: 'bookie-mono-figure' }}
          wrapperProps={{ 'data-third': true }}
        />
        <TextInput
          label="Date"
          {...fieldProps('date')}
          type="date"
          value={form.date}
          onChange={(event) => setField('date')(event.target.value)}
          wrapperProps={{ 'data-third': true }}
        />
        {isIncome ? (
          <TextInput
            label="Source"
            value={form.source ?? ''}
            onChange={(event) => setField('source')(event.target.value)}
          />
        ) : (
          <div className="review-counterparty">
            <Select
              label="Counterparty"
              value={form.payerId ? String(form.payerId) : null}
              onChange={(value) => setField('payerId')(value ? Number(value) : null)}
              data={payers.map((payer) => ({ value: String(payer.id), label: payer.name }))}
              clearable
              clearButtonProps={{ 'aria-label': 'Clear counterparty' }}
              searchable
              placeholder={
                form.suggestedPayerName
                  ? `No match found for "${form.suggestedPayerName}"`
                  : '— None —'
              }
            />
            {!form.payerId && form.suggestedPayerName && (
              <Tooltip label={`Create payer "${form.suggestedPayerName}"`}>
                <ActionIcon
                  variant="default"
                  size={36}
                  loading={creatingPayer}
                  onClick={onCreatePayer}
                  aria-label={`Create payer ${form.suggestedPayerName}`}
                >
                  <IconPlus size={14} />
                </ActionIcon>
              </Tooltip>
            )}
          </div>
        )}
        <div className="review-activity" data-needed={needsActivity || undefined}>
          <Select
            label="Activity"
            {...fieldProps('activityId')}
            aria-describedby={activityNote ? fieldId(item.id, 'activity-note') : undefined}
            searchable
            value={needsActivity ? null : String(form.activityId)}
            onChange={(value) => {
              const next = activities.find((candidate) => String(candidate.id) === String(value));
              setForm((current) => ({
                ...current,
                activityId: value ? Number(value) : null,
                propertyId: next?.property?.id ?? null,
                categoryId: null,
              }));
            }}
            data={activities
              .filter((candidate) => candidate.active && !candidate.needsClassification)
              .map((candidate) => ({ value: String(candidate.id), label: candidate.name }))}
            placeholder="Choose an activity"
          />
          {activityNote && (
            <Text
              id={fieldId(item.id, 'activity-note')}
              size="xs"
              className="review-activity-note"
              title={activityNote}
            >
              {activityNote}
            </Text>
          )}
        </div>
        <Select
          label="Category"
          aria-label="Transaction category"
          {...fieldProps('categoryId')}
          searchable
          value={form.categoryId && !needsActivity ? String(form.categoryId) : null}
          onChange={(value) => setField('categoryId')(value ? Number(value) : null)}
          data={categories}
          placeholder={needsActivity ? 'Choose an activity first' : 'Choose a category'}
          disabled={needsActivity}
        />
        <TextInput
          label="Description"
          {...fieldProps('description')}
          value={form.description}
          onChange={(event) => setField('description')(event.target.value)}
          wrapperProps={{ 'data-description': true }}
        />
      </div>
    </Stack>
  );
}
