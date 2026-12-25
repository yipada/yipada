import { useState } from 'react';
import { NavLink, Outlet, useNavigate } from 'react-router-dom';
import { cn } from '@/lib/utils';
import { Logo } from '@/components/shared/Logo';
import { Button } from '@/components/ui/button';
import { AdminVersionInfo } from './AdminVersionInfo';
import { NavMark } from './NavMark';
import { ArrowLeft, Menu, X } from 'lucide-react';

const navItems = [
  { to: '/admin', label: 'Overview', end: true },
  { to: '/admin/organizations', label: 'Organizations' },
  { to: '/admin/users', label: 'Users' },
  { to: '/admin/connections', label: 'Connections' },
];

export function AdminShell() {
  const navigate = useNavigate();
  const [isMobileMenuOpen, setIsMobileMenuOpen] = useState(false);

  const handleNavClick = () => {
    setIsMobileMenuOpen(false);
  };

  return (
    <div className="flex h-screen bg-background">
      {/* Mobile header with hamburger */}
      <div className="md:hidden fixed top-0 left-0 right-0 h-14 bg-card border-b border-border flex items-center px-4 z-50">
        <button
          onClick={() => setIsMobileMenuOpen(!isMobileMenuOpen)}
          className="p-1 -ml-1 rounded-md hover:bg-muted"
          aria-label={isMobileMenuOpen ? 'Close menu' : 'Open menu'}
        >
          {isMobileMenuOpen ? (
            <X className="w-6 h-6" />
          ) : (
            <Menu className="w-6 h-6" />
          )}
        </button>
        <div className="ml-3 flex items-center gap-2">
          <Logo size="sm" />
          <span className="text-sm text-muted-foreground">/ admin</span>
        </div>
      </div>

      {/* Sidebar - hidden on mobile, visible on md+ */}
      <aside
        className={cn(
          'w-60 border-r border-border bg-card flex flex-col',
          'fixed md:static inset-y-0 left-0 z-40',
          'transition-transform duration-200 ease-in-out',
          // Mobile: slide in/out based on menu state
          // Desktop (md+): always visible with no transform
          isMobileMenuOpen ? 'translate-x-0' : '-translate-x-full',
          'md:translate-x-0'
        )}
      >
        {/* Header - hidden on mobile (we have the mobile header instead) */}
        <div className="h-14 px-5 hidden md:flex items-center gap-3 border-b border-border">
          <Logo size="sm" />
          <span className="text-sm text-muted-foreground">/ admin</span>
        </div>

        {/* Spacer for mobile header */}
        <div className="h-14 md:hidden" />

        {/* Backend version + build time (system admin only) */}
        <AdminVersionInfo />

        {/* Navigation */}
        <nav className="flex-1 p-3 space-y-0.5">
          {navItems.map((item) => (
            <NavLink
              key={item.to}
              to={item.to}
              end={item.end}
              onClick={handleNavClick}
              className={({ isActive }) =>
                cn(
                  'flex items-center gap-2 px-2 py-1.5 rounded-md text-sm transition-colors',
                  isActive
                    ? 'bg-muted text-foreground'
                    : 'text-muted-foreground hover:bg-muted hover:text-foreground'
                )
              }
            >
              {({ isActive }) => (
                <>
                  <NavMark active={isActive} />
                  {item.label}
                </>
              )}
            </NavLink>
          ))}
        </nav>

        {/* Footer */}
        <div className="p-4 border-t border-border">
          <Button
            variant="ghost"
            className="w-full justify-start gap-2 text-muted-foreground hover:text-foreground"
            onClick={() => {
              void navigate('/');
              setIsMobileMenuOpen(false);
            }}
          >
            <ArrowLeft className="w-4 h-4" />
            Back to Dashboard
          </Button>
        </div>
      </aside>

      {/* Overlay for mobile menu */}
      {isMobileMenuOpen && (
        <div
          className="md:hidden fixed inset-0 bg-black/50 z-30"
          onClick={() => setIsMobileMenuOpen(false)}
        />
      )}

      {/* Main content - add top padding for mobile header */}
      <div className="flex-1 flex flex-col overflow-hidden pt-14 md:pt-0">
        <main className="flex-1 overflow-auto p-4 sm:p-6">
          <Outlet />
        </main>
      </div>
    </div>
  );
}
