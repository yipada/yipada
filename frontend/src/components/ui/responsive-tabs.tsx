import { Tabs, TabsList, TabsTrigger } from '@/components/ui/tabs';
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select';

interface Tab {
  value: string;
  label: string;
}

interface ResponsiveTabsProps {
  tabs: Tab[];
  value: string;
  onValueChange: (value: string) => void;
  /** Tailwind breakpoint at which to switch from dropdown to tabs. Default: "sm" */
  breakpoint?: 'sm' | 'md' | 'lg';
  children?: React.ReactNode;
}

/**
 * Renders a Select dropdown on small screens and horizontal tabs on wider screens.
 * Children (tab content) are rendered outside the Tabs context — use conditional
 * rendering based on the `value` prop rather than TabsContent.
 */
export function ResponsiveTabs({ tabs, value, onValueChange, breakpoint = 'sm', children }: ResponsiveTabsProps) {
  const showClass = breakpoint === 'lg' ? 'lg:hidden' : breakpoint === 'md' ? 'md:hidden' : 'sm:hidden';
  const hideClass = breakpoint === 'lg' ? 'hidden lg:block' : breakpoint === 'md' ? 'hidden md:block' : 'hidden sm:block';

  return (
    <div>
      {/* Dropdown on small screens */}
      <div className={showClass}>
        <Select value={value} onValueChange={onValueChange}>
          <SelectTrigger className="w-[200px]">
            <SelectValue />
          </SelectTrigger>
          <SelectContent>
            {tabs.map((tab) => (
              <SelectItem key={tab.value} value={tab.value}>{tab.label}</SelectItem>
            ))}
          </SelectContent>
        </Select>
      </div>

      {/* Tabs on wider screens */}
      <div className={hideClass}>
        <Tabs value={value} onValueChange={onValueChange}>
          <TabsList>
            {tabs.map((tab) => (
              <TabsTrigger key={tab.value} value={tab.value}>{tab.label}</TabsTrigger>
            ))}
          </TabsList>
        </Tabs>
      </div>

      {children}
    </div>
  );
}
