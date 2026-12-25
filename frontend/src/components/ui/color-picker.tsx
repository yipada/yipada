import { cn } from '@/lib/utils';
import { COLOR_PALETTE, generateColorFromName } from '@/lib/color-utils';
import { Check, Sparkles } from 'lucide-react';

interface ColorPickerProps {
  value: string;
  onChange: (color: string) => void;
  projectName?: string;
  className?: string;
}

export function ColorPicker({ value, onChange, projectName, className }: ColorPickerProps) {
  const autoColor = projectName ? generateColorFromName(projectName) : null;
  const isAutoSelected = autoColor && value === autoColor;

  // A saved colour that is no longer offered still shows up as the current choice
  const colors = COLOR_PALETTE.includes(value) || isAutoSelected || !value
    ? COLOR_PALETTE
    : [value, ...COLOR_PALETTE];

  return (
    <div className={cn('flex flex-wrap gap-2', className)}>
      {autoColor && (
        <button
          type="button"
          onClick={() => { onChange(autoColor); }}
          className={cn(
            'relative w-7 h-7 rounded-md flex items-center justify-center transition-all',
            'ring-2 ring-offset-2 ring-offset-background',
            isAutoSelected
              ? 'ring-foreground'
              : 'ring-transparent hover:ring-muted-foreground/50'
          )}
          style={{ backgroundColor: autoColor }}
          title="Auto (based on name)"
        >
          <Sparkles className="w-4 h-4 text-primary-foreground" />
          {isAutoSelected && (
            <span className="absolute -top-1 -right-1 w-4 h-4 bg-foreground rounded-md flex items-center justify-center">
              <Check className="w-3 h-3 text-background" />
            </span>
          )}
        </button>
      )}

      {colors.map((color) => {
        const isSelected = value === color && !isAutoSelected;
        return (
          <button
            key={color}
            type="button"
            onClick={() => { onChange(color); }}
            className={cn(
              'relative w-7 h-7 rounded-md transition-all',
              'ring-2 ring-offset-2 ring-offset-background',
              isSelected
                ? 'ring-foreground'
                : 'ring-transparent hover:ring-muted-foreground/50'
            )}
            style={{ backgroundColor: color }}
            title={color}
          >
            {isSelected && (
              <Check className="w-4 h-4 text-primary-foreground absolute inset-0 m-auto" />
            )}
          </button>
        );
      })}
    </div>
  );
}
