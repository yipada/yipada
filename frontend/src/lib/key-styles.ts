import type { FlagKeyStyle } from '@/api/types';

export const FLAG_KEY_STYLES: { value: FlagKeyStyle; label: string; example: string }[] = [
  { value: 'Kebab', label: 'kebab-case', example: 'my-feature-flag' },
  { value: 'Camel', label: 'camelCase', example: 'myFeatureFlag' },
  { value: 'Snake', label: 'snake_case', example: 'my_feature_flag' },
  { value: 'Pascal', label: 'PascalCase', example: 'MyFeatureFlag' },
  { value: 'Dot', label: 'dot.notation', example: 'my.feature.flag' },
  { value: 'ScreamingSnake', label: 'SCREAMING_SNAKE', example: 'MY_FEATURE_FLAG' },
];

/** Split a name string into lowercase words */
function toWords(name: string): string[] {
  return name
    .trim()
    .split(/[^a-zA-Z0-9]+/)
    .filter(Boolean)
    .map((w) => w.toLowerCase());
}

/** Convert a flag name (e.g. "My Feature Flag") to a key in the given style */
export function nameToKey(name: string, style: FlagKeyStyle): string {
  const words = toWords(name);
  if (words.length === 0) return '';

  switch (style) {
    case 'Kebab':
      return words.join('-');
    case 'Camel':
      return words[0] + words.slice(1).map(capitalize).join('');
    case 'Snake':
      return words.join('_');
    case 'Pascal':
      return words.map(capitalize).join('');
    case 'Dot':
      return words.join('.');
    case 'ScreamingSnake':
      return words.map((w) => w.toUpperCase()).join('_');
  }
}

function capitalize(s: string): string {
  return s.charAt(0).toUpperCase() + s.slice(1);
}

/** Allowed character pattern per style */
const ALLOWED_CHARS: Record<FlagKeyStyle, RegExp> = {
  Kebab: /[^a-z0-9-]/g,
  Camel: /[^a-zA-Z0-9]/g,
  Snake: /[^a-z0-9_]/g,
  Pascal: /[^a-zA-Z0-9]/g,
  Dot: /[^a-z0-9.]/g,
  ScreamingSnake: /[^A-Z0-9_]/g,
};

/** Sanitize a manually-typed key to only contain valid characters for the style */
export function sanitizeKey(key: string, style: FlagKeyStyle): string {
  return key.replace(ALLOWED_CHARS[style], '');
}

/** Placeholder text for the key input */
export function keyPlaceholder(style: FlagKeyStyle): string {
  const entry = FLAG_KEY_STYLES.find((s) => s.value === style);
  return entry?.example ?? 'my-feature';
}
