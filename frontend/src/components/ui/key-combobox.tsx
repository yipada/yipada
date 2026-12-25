import * as React from "react"
import { Command } from "cmdk"
import { cn } from "@/lib/utils"
import { Check, ChevronDown, Info, X } from "lucide-react"

export interface ContextKeySuggestion {
  key: string;
  lastSeenAt: string;
}

interface KeyComboboxProps {
  value: string;
  onChange: (value: string) => void;
  suggestions: ContextKeySuggestion[];
  placeholder?: string;
  disabled?: boolean;
  className?: string;
}

export function KeyCombobox({
  value,
  onChange,
  suggestions,
  placeholder = "trait key",
  disabled = false,
  className,
}: KeyComboboxProps) {
  const [open, setOpen] = React.useState(false)
  const [inputValue, setInputValue] = React.useState(value)
  const [dropUp, setDropUp] = React.useState(false)
  const [showInfoTooltip, setShowInfoTooltip] = React.useState(false)
  const inputRef = React.useRef<HTMLInputElement>(null)
  const containerRef = React.useRef<HTMLDivElement>(null)
  const infoRef = React.useRef<HTMLDivElement>(null)
  const [tooltipPos, setTooltipPos] = React.useState({ top: 0, left: 0 })

  // Sync inputValue with external value prop
  React.useEffect(() => {
    setInputValue(value)
  }, [value])

  // Check if dropdown should appear above input
  React.useEffect(() => {
    if (open && containerRef.current) {
      const rect = containerRef.current.getBoundingClientRect()
      const spaceBelow = window.innerHeight - rect.bottom
      const dropdownHeight = 200 // approximate max height of dropdown
      setDropUp(spaceBelow < dropdownHeight && rect.top > dropdownHeight)
    }
  }, [open])

  // Update tooltip position when showing
  React.useEffect(() => {
    if (showInfoTooltip && infoRef.current) {
      const rect = infoRef.current.getBoundingClientRect()
      setTooltipPos({
        top: rect.top - 8,
        left: rect.right - 256, // 256 = w-64 = 16rem
      })
    }
  }, [showInfoTooltip])

  // Filter suggestions based on input
  const filteredSuggestions = React.useMemo(() => {
    if (!inputValue.trim()) return suggestions
    const lower = inputValue.toLowerCase()
    return suggestions.filter(s => s.key.toLowerCase().includes(lower))
  }, [suggestions, inputValue])

  // Close dropdown on outside click
  React.useEffect(() => {
    const handleClickOutside = (e: MouseEvent) => {
      if (containerRef.current && !containerRef.current.contains(e.target as Node)) {
        setOpen(false)
      }
    }
    document.addEventListener('mousedown', handleClickOutside)
    return () => { document.removeEventListener('mousedown', handleClickOutside); }
  }, [])

  const handleInputChange = (e: React.ChangeEvent<HTMLInputElement>) => {
    const displayValue = e.target.value
    // Map display text back to internal value
    const newValue = displayValue === "Targeting Key" ? "targetingKey" : displayValue
    setInputValue(newValue)
    onChange(newValue)
    if (!open) setOpen(true)
  }

  const handleSelect = (key: string) => {
    setInputValue(key)
    onChange(key)
    setOpen(false)
    inputRef.current?.focus()
  }

  const handleKeyDown = (e: React.KeyboardEvent) => {
    if (e.key === 'Escape') {
      setOpen(false)
    } else if (e.key === 'ArrowDown' && !open) {
      setOpen(true)
    }
  }

  const handleClear = (e: React.MouseEvent) => {
    e.stopPropagation()
    setInputValue("")
    onChange("")
    setOpen(true)
    inputRef.current?.focus()
  }

  const showTargetingKey = !inputValue.trim() || "targetingkey".includes(inputValue.toLowerCase()) || "targeting key".includes(inputValue.toLowerCase())

  return (
    <div ref={containerRef} className={cn("relative", className)}>
      <div className="relative">
        <input
          ref={inputRef}
          type="text"
          value={inputValue === "targetingKey" ? "Targeting Key" : inputValue}
          onChange={handleInputChange}
          onFocus={() => { setOpen(true); }}
          onKeyDown={handleKeyDown}
          placeholder={placeholder}
          disabled={disabled}
          className={cn(
            "flex h-9 w-full rounded-md border border-input bg-field px-3 py-2 text-base text-foreground ring-offset-background transition-colors placeholder:text-muted-foreground focus-visible:outline-none focus-visible:border-ring focus-visible:ring-1 focus-visible:ring-ring disabled:cursor-not-allowed disabled:opacity-50 md:text-sm",
            inputValue.trim() ? "pr-14" : "pr-8",
            !inputValue.trim() && "border-destructive"
          )}
        />
        <div className="absolute right-2 top-1/2 -translate-y-1/2 flex items-center gap-1">
          {inputValue.trim() && !disabled && (
            <button
              type="button"
              onClick={handleClear}
              className="text-muted-foreground hover:text-foreground p-0.5 rounded hover:bg-muted/50"
            >
              <X className="h-3.5 w-3.5" />
            </button>
          )}
          <button
            type="button"
            onClick={() => { setOpen(!open); }}
            disabled={disabled}
            className="text-muted-foreground hover:text-foreground disabled:opacity-50"
          >
            <ChevronDown className={cn("h-4 w-4 transition-transform", open && "rotate-180")} />
          </button>
        </div>
      </div>

      {open && (
        <Command className={cn(
          "absolute z-50 w-full rounded-md border border-input bg-popover",
          dropUp ? "bottom-full mb-1" : "top-full mt-1"
        )}>
          <Command.List className="max-h-48 overflow-y-auto p-1">
            {/* Special targetingKey option - always visible */}
            {showTargetingKey && (
              <Command.Item
                value="targetingKey"
                onSelect={() => { handleSelect("targetingKey"); }}
                className="flex items-center justify-between px-3 py-2 text-sm cursor-pointer rounded-sm hover:bg-muted data-[selected=true]:bg-muted"
              >
                <div className="flex items-center gap-2">
                  {value === "targetingKey" && <Check className="h-3 w-3 text-primary" />}
                  <span className="font-medium">Targeting Key</span>
                </div>
                <div
                  ref={infoRef}
                  onMouseEnter={() => { setShowInfoTooltip(true); }}
                  onMouseLeave={() => { setShowInfoTooltip(false); }}
                >
                  <Info className={cn("h-3.5 w-3.5 cursor-help", showInfoTooltip ? "text-foreground" : "text-muted-foreground")} />
                </div>
              </Command.Item>
            )}
            {/* Divider between targetingKey and observed keys */}
            {showTargetingKey && filteredSuggestions.length > 0 && (
              <div className="my-1 border-t border-border" />
            )}
            {/* Observed keys */}
            {filteredSuggestions.map((suggestion) => (
              <Command.Item
                key={suggestion.key}
                value={suggestion.key}
                onSelect={() => { handleSelect(suggestion.key); }}
                className="flex items-center gap-2 px-3 py-2 text-sm cursor-pointer rounded-sm hover:bg-muted data-[selected=true]:bg-muted"
              >
                {value === suggestion.key && <Check className="h-3 w-3 text-primary" />}
                <span className={cn(value === suggestion.key ? "font-medium" : "")}>
                  {suggestion.key}
                </span>
              </Command.Item>
            ))}
            {/* Empty state when nothing matches */}
            {inputValue.trim() && !showTargetingKey && filteredSuggestions.length === 0 && (
              <Command.Empty className="py-2 px-3 text-sm text-muted-foreground">
                No matching keys found
              </Command.Empty>
            )}
          </Command.List>
        </Command>
      )}

      {/* Tooltip rendered outside the dropdown to avoid clipping */}
      {showInfoTooltip && (
        <div
          className="fixed w-64 p-2 text-xs bg-popover text-popover-foreground border border-border rounded-md z-[200] pointer-events-none"
          style={{ top: tooltipPos.top, left: tooltipPos.left, transform: 'translateY(-100%)' }}
        >
          The unique identifier for the user or entity being evaluated (e.g. user ID, session ID). This is the 'targetingKey' field from the evaluation context.
        </div>
      )}
    </div>
  )
}
