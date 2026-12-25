import type { FlagValueType } from '@/api/types';

export function getDefaultValueForType(flagValueType: FlagValueType): string {
  switch (flagValueType) {
    case 'Boolean': return 'true';
    case 'String': return '';
    case 'Integer': return '0';
    case 'Decimal': return '0.0';
    case 'Object': return '{}';
    default: return 'true';
  }
}
