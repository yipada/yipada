import { cn } from "@/lib/utils"

interface StatusProps {
  on: boolean
  onLabel?: string
  offLabel?: string
  className?: string
}

/** Console-style state: a filled green dot when on, a hollow grey ring when off. */
export function Status({ on, onLabel = "on", offLabel = "off", className }: StatusProps) {
  return (
    <span className={cn("inline-flex items-center gap-1.5 text-xs", on ? "text-primary" : "text-muted-foreground", className)}>
      <span aria-hidden="true" className={cn("h-2 w-2 rounded-full border border-current", on && "bg-current")} />
      {on ? onLabel : offLabel}
    </span>
  )
}
