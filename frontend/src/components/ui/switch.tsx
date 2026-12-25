import * as React from "react"
import * as SwitchPrimitives from "@radix-ui/react-switch"

import { cn } from "@/lib/utils"

/** The logo mark as a control: green with a chevron in the knob when on, hollow and grey when off. */
const Switch = ({ ref, className, ...props }: React.ComponentPropsWithoutRef<typeof SwitchPrimitives.Root> & { ref?: React.RefObject<React.ComponentRef<typeof SwitchPrimitives.Root> | null> }) => (
  <SwitchPrimitives.Root
    className={cn(
      "peer inline-flex h-[22px] w-[38px] shrink-0 cursor-pointer items-center rounded-full border transition-colors duration-150 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2 focus-visible:ring-offset-background disabled:cursor-not-allowed disabled:opacity-60 data-[state=checked]:border-primary data-[state=checked]:bg-primary data-[state=unchecked]:border-input data-[state=unchecked]:bg-transparent",
      className
    )}
    {...props}
    ref={ref}
  >
    <SwitchPrimitives.Thumb
      className={cn(
        "group pointer-events-none flex h-4 w-4 items-center justify-center rounded-full transition-transform duration-150 data-[state=checked]:translate-x-[18px] data-[state=checked]:bg-white data-[state=unchecked]:translate-x-[2px] data-[state=unchecked]:bg-muted-foreground"
      )}
    >
      <svg viewBox="0 0 16 16" className="h-4 w-4 opacity-0 group-data-[state=checked]:opacity-100" aria-hidden="true">
        <path d="M6.2 4.6 L10 8 L6.2 11.4" fill="none" stroke="#0d874f" strokeWidth="2.2" strokeLinecap="round" strokeLinejoin="round" />
      </svg>
    </SwitchPrimitives.Thumb>
  </SwitchPrimitives.Root>
)
Switch.displayName = SwitchPrimitives.Root.displayName

export { Switch }
