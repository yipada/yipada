import { useMemo } from 'react';
import type { WebhookEventType } from '@/api/types';
import { Button } from '@/components/ui/button';
import { Checkbox } from '@/components/ui/checkbox';
import { Label } from '@/components/ui/label';
import type { WebhookEventTypeOption } from './webhook-event-types';

interface WebhookEventTypeSelectorProps {
  label?: string;
  options: WebhookEventTypeOption[];
  selected: WebhookEventType[];
  onChange: (next: WebhookEventType[]) => void;
  disabled?: boolean;
  error?: string;
}

export function WebhookEventTypeSelector({
  label = 'Event types',
  options,
  selected,
  onChange,
  disabled,
  error,
}: WebhookEventTypeSelectorProps) {
  const toggleEventType = (eventType: WebhookEventType, checked: boolean) => {
    if (checked) {
      onChange(selected.includes(eventType) ? selected : [...selected, eventType]);
    } else {
      onChange(selected.filter((value) => value !== eventType));
    }
  };

  const grouped = useMemo(() => {
    const groups: Record<string, WebhookEventTypeOption[]> = {};
    for (const option of options) {
      const group = option.group;
      (groups[group] ??= []).push(option);
    }
    return groups;
  }, [options]);

  const groupNames = useMemo(() => Object.keys(grouped), [grouped]);

  return (
    <div className="space-y-2">
      <div className="flex items-center justify-between gap-2">
        <Label>{label}</Label>
        <div className="flex items-center gap-2">
          <Button
            type="button"
            variant="ghost"
            size="sm"
            className="h-auto px-2 py-1 text-xs"
            aria-label="Select all event types"
            onClick={() => { onChange(options.map((o) => o.value)); }}
            disabled={disabled}
          >
            Select all
          </Button>
          <Button
            type="button"
            variant="ghost"
            size="sm"
            className="h-auto px-2 py-1 text-xs"
            aria-label="Clear all event types"
            onClick={() => { onChange([]); }}
            disabled={disabled}
          >
            Clear
          </Button>
        </div>
      </div>
      <div className="max-h-40 overflow-y-auto rounded-md border border-border p-3 space-y-3">
        {groupNames.map((groupName) => (
          <div key={groupName} className="space-y-2">
            <p className="text-xs font-semibold uppercase tracking-wider text-muted-foreground">
              {groupName}
            </p>
            {grouped[groupName].map((eventType) => (
              <label
                key={eventType.value}
                className="flex items-start gap-3 cursor-pointer"
              >
                <Checkbox
                  checked={selected.includes(eventType.value)}
                  onCheckedChange={(checked) => { toggleEventType(eventType.value, checked === true); }}
                  disabled={disabled}
                />
                <div>
                  <p className="text-sm font-medium">{eventType.label}</p>
                  {eventType.description && (
                    <p className="text-xs text-muted-foreground">{eventType.description}</p>
                  )}
                </div>
              </label>
            ))}
          </div>
        ))}
      </div>
      {error && <p className="text-xs text-destructive">{error}</p>}
    </div>
  );
}
