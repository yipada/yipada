/** Colours offered for projects and environments. Muted, so they mark things without competing with "on" green. */
export const COLOR_OPTIONS = [
  { value: '#5b86c0', label: 'Blue' },
  { value: '#cf9a45', label: 'Amber' },
  { value: '#c9655a', label: 'Brick' },
  { value: '#8f7fbf', label: 'Violet' },
  { value: '#5a9bb0', label: 'Steel' },
  { value: '#b0708f', label: 'Plum' },
  { value: '#6f9a72', label: 'Moss' },
  { value: '#6b7686', label: 'Slate' },
];

export const COLOR_PALETTE = COLOR_OPTIONS.map((option) => option.value);

/**
 * Generate a consistent color from a string using a simple hash.
 * Always returns a color from the palette for visual consistency.
 */
export function generateColorFromName(name: string): string {
  let hash = 0;
  for (let i = 0; i < name.length; i++) {
    const char = name.charCodeAt(i);
    hash = ((hash << 5) - hash) + char;
    hash = hash & hash; // Convert to 32-bit integer
  }

  const index = Math.abs(hash) % COLOR_PALETTE.length;
  return COLOR_PALETTE[index];
}

/**
 * Get the display color for a project.
 * Uses the user-selected color if provided, otherwise generates from name.
 */
export function getDisplayColor(name: string, userColor?: string | null): string {
  if (userColor) {
    return userColor;
  }
  return generateColorFromName(name);
}

/**
 * Get initials from a project name (1-2 characters).
 */
export function getInitials(name: string): string {
  const words = name.trim().split(/\s+/);
  if (words.length === 1) {
    return words[0].substring(0, 2).toUpperCase();
  }
  return (words[0][0] + words[1][0]).toUpperCase();
}
