import { cn } from '@/lib/utils';

/** The ">" in front of the active item. Keeps its width when inactive so labels never shift. */
export function NavMark({ active }: { active: boolean }) {
  return (
    <span aria-hidden="true" className={cn('w-[1ch] shrink-0 text-primary', !active && 'invisible')}>
      &gt;
    </span>
  );
}
