import type { WebhookEventType } from '@/api/types';

export interface WebhookEventTypeOption {
  value: WebhookEventType;
  label: string;
  description?: string;
  group: string;
}

export const WEBHOOK_EVENT_TYPES: WebhookEventTypeOption[] = [
  // Flags
  {
    value: 'flag.created',
    label: 'Flag created',
    description: 'Sent when a feature flag is created',
    group: 'Flags',
  },
  {
    value: 'flag.updated',
    label: 'Flag updated',
    description: 'Sent when flag metadata is updated',
    group: 'Flags',
  },
  {
    value: 'flag.deleted',
    label: 'Flag archived',
    description: 'Sent when a feature flag is archived',
    group: 'Flags',
  },
  {
    value: 'flag.rules.created',
    label: 'Flag rules created',
    description: 'Sent when rules are created for a flag in an environment',
    group: 'Flags',
  },
  {
    value: 'flag.rules.updated',
    label: 'Flag rules updated',
    description: 'Sent when existing flag rules are updated',
    group: 'Flags',
  },
  // Environments
  {
    value: 'environment.created',
    label: 'Environment created',
    description: 'Sent when an environment is created',
    group: 'Environments',
  },
  {
    value: 'environment.updated',
    label: 'Environment updated',
    description: 'Sent when an environment is updated',
    group: 'Environments',
  },
  {
    value: 'environment.deleted',
    label: 'Environment deleted',
    description: 'Sent when an environment is deleted',
    group: 'Environments',
  },
  // Segments
  {
    value: 'segment.created',
    label: 'Segment created',
    description: 'Sent when a segment is created',
    group: 'Segments',
  },
  {
    value: 'segment.updated',
    label: 'Segment updated',
    description: 'Sent when a segment is updated',
    group: 'Segments',
  },
  {
    value: 'segment.deleted',
    label: 'Segment deleted',
    description: 'Sent when a segment is deleted',
    group: 'Segments',
  },
  // API Keys
  {
    value: 'apikey.rotated',
    label: 'API key rotated',
    description: 'Sent when an API key is rotated',
    group: 'API Keys',
  },
  // Projects
  {
    value: 'project.updated',
    label: 'Project updated',
    description: 'Sent when project settings are updated',
    group: 'Projects',
  },
];
