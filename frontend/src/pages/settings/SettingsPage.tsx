import { useState, useEffect } from 'react';
import { useNavigate } from 'react-router-dom';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { Button } from '@/components/ui/button';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { Alert, AlertDescription } from '@/components/ui/alert';
import { useToast } from '@/hooks/use-toast';
import { useAuth } from '@/lib/auth-context';
import { useTheme } from '@/lib/theme-context';
import { updateProfile, getPreferences, updatePreferences, logoutEverywhere } from '@/api/auth';
import { ApiError } from '@/api/client';
import { ArrowLeft, Sun, Moon, Trash2, LogOut } from 'lucide-react';
import { DeleteAccountDialog } from './DeleteAccountDialog';
import { PasswordCard } from './PasswordCard';

export function SettingsPage() {
  const navigate = useNavigate();
  const { toast } = useToast();
  const { user, refreshUser } = useAuth();
  const { theme, setTheme } = useTheme();
  const queryClient = useQueryClient();

  // Profile form state
  const [firstName, setFirstName] = useState('');
  const [lastName, setLastName] = useState('');
  const [isSavingProfile, setIsSavingProfile] = useState(false);
  const [profileError, setProfileError] = useState('');

  // Theme state
  const [isSavingTheme, setIsSavingTheme] = useState(false);

  // Delete account dialog state
  const [isDeleteDialogOpen, setIsDeleteDialogOpen] = useState(false);

  // Security section state
  const [isLoggingOutEverywhere, setIsLoggingOutEverywhere] = useState(false);

  // Initialize form with user data
  useEffect(() => {
    if (user) {
      setFirstName(user.firstName);
      setLastName(user.lastName);
    }
  }, [user]);

  // Fetch theme preference from API
  const { data: preferences } = useQuery({
    queryKey: ['preferences'],
    queryFn: getPreferences,
  });

  // Update theme when preferences load
  useEffect(() => {
    if (preferences) {
      setTheme(preferences.theme);
    }
  }, [preferences, setTheme]);

  const handleSaveProfile = async (e: React.SubmitEvent<HTMLFormElement>) => {
    e.preventDefault();
    setProfileError('');
    setIsSavingProfile(true);

    try {
      await updateProfile({ firstName, lastName });
      await refreshUser();
      toast({
        title: 'Profile updated',
        description: 'Your profile has been saved.',
        variant: 'success',
      });
    } catch (err) {
      if (err instanceof ApiError) {
        setProfileError(err.message);
      } else {
        setProfileError('Failed to update profile');
      }
    } finally {
      setIsSavingProfile(false);
    }
  };

  const handleLogoutEverywhere = async () => {
    setIsLoggingOutEverywhere(true);
    try {
      await logoutEverywhere();
      toast({
        title: 'Logged out from all devices',
        description: 'You have been logged out from all devices. Please log in again.',
        variant: 'success',
      });
      // Redirect to login after a brief delay
      setTimeout(() => {
        window.location.href = '/login';
      }, 1500);
    } catch {
      toast({
        title: 'Error',
        description: 'Failed to log out from all devices',
        variant: 'destructive',
      });
      setIsLoggingOutEverywhere(false);
    }
  };

  const handleThemeChange = async (newTheme: 'light' | 'dark') => {
    setIsSavingTheme(true);
    // Optimistically update
    setTheme(newTheme);

    try {
      await updatePreferences({ theme: newTheme });
      queryClient.setQueryData(['preferences'], { theme: newTheme });
    } catch {
      // Revert on error
      setTheme(theme);
      toast({
        title: 'Error',
        description: 'Failed to save theme preference',
        variant: 'destructive',
      });
    } finally {
      setIsSavingTheme(false);
    }
  };

  if (!user) {
    return null;
  }

  return (
    <div className="min-h-screen bg-background">
      <div className="max-w-2xl mx-auto px-4 py-8">
        <button
          onClick={() => navigate(-1)}
          className="flex items-center gap-2 text-sm text-muted-foreground hover:text-foreground mb-6 transition-colors"
        >
          <ArrowLeft className="w-4 h-4" />
          Back
        </button>

        <div className="mb-8">
          <h1 className="text-lg font-semibold">Settings</h1>
          <p className="text-muted-foreground text-sm">Manage your account settings and preferences</p>
        </div>

        <div className="space-y-6">
          {/* Profile Card */}
          <Card>
            <CardHeader>
              <CardTitle>Profile</CardTitle>
              <CardDescription>Update your personal information</CardDescription>
            </CardHeader>
            <CardContent>
              <form onSubmit={handleSaveProfile} className="space-y-4">
                {profileError && (
                  <Alert variant="destructive">
                    <AlertDescription>{profileError}</AlertDescription>
                  </Alert>
                )}

                <div className="space-y-2">
                  <Label htmlFor="email">Email</Label>
                  <Input
                    id="email"
                    type="email"
                    value={user.email}
                    disabled
                    className="bg-muted"
                  />
                  <p className="text-xs text-muted-foreground">Email cannot be changed</p>
                </div>

                <div className="grid grid-cols-2 gap-4">
                  <div className="space-y-2">
                    <Label htmlFor="firstName">First Name</Label>
                    <Input
                      id="firstName"
                      value={firstName}
                      onChange={(e) => { setFirstName(e.target.value); }}
                      required
                    />
                  </div>
                  <div className="space-y-2">
                    <Label htmlFor="lastName">Last Name</Label>
                    <Input
                      id="lastName"
                      value={lastName}
                      onChange={(e) => { setLastName(e.target.value); }}
                      required
                    />
                  </div>
                </div>

                <Button
                  type="submit"
                  className="bg-primary hover:bg-primary-dark"
                  disabled={isSavingProfile}
                >
                  {isSavingProfile ? 'Saving...' : 'Save Changes'}
                </Button>
              </form>
            </CardContent>
          </Card>

          {/* Appearance Card */}
          <Card>
            <CardHeader>
              <CardTitle>Appearance</CardTitle>
              <CardDescription>Customize how Yipada looks</CardDescription>
            </CardHeader>
            <CardContent>
              <div className="space-y-4">
                <Label>Theme</Label>
                <div className="flex gap-4">
                  <button
                    type="button"
                    onClick={() => handleThemeChange('dark')}
                    disabled={isSavingTheme}
                    className={`flex-1 flex items-center justify-center gap-3 p-4 rounded-lg border-2 transition-colors ${
                      theme === 'dark'
                        ? 'border-primary bg-primary/10'
                        : 'border-border hover:border-muted-foreground'
                    }`}
                  >
                    <Moon className="w-5 h-5" />
                    <span className="font-medium">Dark</span>
                  </button>
                  <button
                    type="button"
                    onClick={() => handleThemeChange('light')}
                    disabled={isSavingTheme}
                    className={`flex-1 flex items-center justify-center gap-3 p-4 rounded-lg border-2 transition-colors ${
                      theme === 'light'
                        ? 'border-primary bg-primary/10'
                        : 'border-border hover:border-muted-foreground'
                    }`}
                  >
                    <Sun className="w-5 h-5" />
                    <span className="font-medium">Light</span>
                  </button>
                </div>
              </div>
            </CardContent>
          </Card>

          {/* Password Card */}
          <PasswordCard />

          {/* Security Card */}
          <Card>
            <CardHeader>
              <CardTitle>Security</CardTitle>
              <CardDescription>Manage your account security and active sessions</CardDescription>
            </CardHeader>
            <CardContent>
              <div className="flex items-center justify-between">
                <div>
                  <p className="text-sm font-medium">Log out of all devices</p>
                  <p className="text-sm text-muted-foreground">
                    End all active sessions on all devices, including this one
                  </p>
                </div>
                <Button
                  variant="outline"
                  onClick={handleLogoutEverywhere}
                  disabled={isLoggingOutEverywhere}
                >
                  <LogOut className="w-4 h-4" />
                  {isLoggingOutEverywhere ? 'Logging out...' : 'Log out everywhere'}
                </Button>
              </div>
            </CardContent>
          </Card>

          {/* Delete Account Card */}
          <Card className="border-destructive/50">
            <CardHeader>
              <CardTitle className="text-destructive">Danger Zone</CardTitle>
              <CardDescription>Irreversible actions for your account</CardDescription>
            </CardHeader>
            <CardContent>
              <div className="flex items-center justify-between">
                <div>
                  <p className="text-sm font-medium">Delete Account</p>
                  <p className="text-sm text-muted-foreground">
                    Permanently delete your account and all associated data
                  </p>
                </div>
                <Button
                  variant="destructive"
                  onClick={() => { setIsDeleteDialogOpen(true); }}
                >
                  <Trash2 className="w-4 h-4" />
                  Delete Account
                </Button>
              </div>
            </CardContent>
          </Card>
        </div>

        <DeleteAccountDialog
          open={isDeleteDialogOpen}
          onOpenChange={setIsDeleteDialogOpen}
          user={user}
        />
      </div>
    </div>
  );
}
