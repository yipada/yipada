import * as React from "react"
import { cn } from "@/lib/utils"

interface EmptyStateProps {
  title: string
  description?: string
  children?: React.ReactNode
  className?: string
}

/** Reads like an idle prompt: what is (not) here, and what to do next. */
export function EmptyState({ title, description, children, className }: EmptyStateProps) {
  return (
    <div className={cn("px-6 py-12 sm:px-10", className)}>
      <h3 className="flex gap-2.5 text-base font-medium text-foreground">
        <span aria-hidden="true" className="text-primary">&gt;</span>
        {title}
      </h3>
      <div className="pl-[1.15rem] sm:pl-5">
        {description && <p className="mt-1.5 max-w-md text-sm text-muted-foreground">{description}</p>}
        {children && <div className="mt-5 flex flex-wrap items-center gap-3">{children}</div>}
      </div>
    </div>
  )
}
