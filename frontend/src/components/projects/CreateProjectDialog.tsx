import { useState, useEffect, useRef } from 'react';
import { useNavigate } from 'react-router-dom';
import { Button } from '@/components/ui/button';
import { Dialog, DialogContent, DialogDescription, DialogFooter, DialogHeader, DialogTitle } from '@/components/ui/dialog';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select';
import { Alert, AlertDescription } from '@/components/ui/alert';
import { ColorPicker } from '@/components/ui/color-picker';
import { useToast } from '@/hooks/use-toast';
import { createProject } from '@/api/projects';
import { ApiError } from '@/api/client';
import { Plus, X } from 'lucide-react';
import { COLOR_OPTIONS, generateColorFromName } from '@/lib/color-utils';

interface Environment {
  name: string;
  color: string;
}

interface CreateProjectDialogProps {
  orgId: string;
  open: boolean;
  onOpenChange: (open: boolean) => void;
  onSuccess?: () => void;
}

export function CreateProjectDialog({ orgId, open, onOpenChange, onSuccess }: CreateProjectDialogProps) {
  const navigate = useNavigate();
  const { toast } = useToast();

  const [step, setStep] = useState(1);
  const [projectName, setProjectName] = useState('');
  const [projectColor, setProjectColor] = useState(() => generateColorFromName(''));
  const [environments, setEnvironments] = useState<Environment[]>([
    { name: 'Development', color: '#5b86c0' },
    { name: 'Production', color: '#c9655a' },
  ]);
  const [error, setError] = useState('');
  const [isCreating, setIsCreating] = useState(false);
  const step2FormRef = useRef<HTMLFormElement>(null);

  // Update color when project name changes (always sync to generated color unless user picked different)
  const handleNameChange = (name: string) => {
    const wasAutoColor = projectColor === generateColorFromName(projectName);
    setProjectName(name);
    if (wasAutoColor || !projectName) {
      setProjectColor(generateColorFromName(name));
    }
  };

  // Handle Enter key on step 2 when no input is focused
  useEffect(() => {
    if (!open || step !== 2) return;

    const handleKeyDown = (e: KeyboardEvent) => {
      if (e.key === 'Enter' && !e.shiftKey) {
        const target = e.target as HTMLElement;
        // Don't interfere with select dropdowns
        if (target.closest('[role="listbox"]') || target.closest('[role="option"]')) {
          return;
        }
        e.preventDefault();
        step2FormRef.current?.requestSubmit();
      }
    };

    document.addEventListener('keydown', handleKeyDown);
    return () => { document.removeEventListener('keydown', handleKeyDown); };
  }, [open, step]);

  const updateEnvironmentName = (index: number, value: string) => {
    const newEnvs = [...environments];
    newEnvs[index].name = value;
    setEnvironments(newEnvs);
  };

  const updateEnvironmentColor = (index: number, color: string) => {
    const newEnvs = [...environments];
    newEnvs[index].color = color;
    setEnvironments(newEnvs);
  };

  const addEnvironment = () => {
    const usedColors = environments.map(e => e.color);
    const availableColor = COLOR_OPTIONS.find(c => !usedColors.includes(c.value))?.value ?? COLOR_OPTIONS[0].value;
    setEnvironments([...environments, { name: '', color: availableColor }]);
  };

  const removeEnvironment = (index: number) => {
    if (environments.length > 1) {
      setEnvironments(environments.filter((_, i) => i !== index));
    }
  };

  const resetForm = () => {
    setStep(1);
    setProjectName('');
    setProjectColor(generateColorFromName(''));
    setEnvironments([
      { name: 'Development', color: '#5b86c0' },
      { name: 'Production', color: '#c9655a' },
    ]);
    setError('');
  };

  const handleNext = (e: React.SubmitEvent<HTMLFormElement>) => {
    e.preventDefault();
    setStep(2);
  };

  const handleSubmit = async (e: React.SubmitEvent<HTMLFormElement>) => {
    e.preventDefault();
    if (!orgId) return;

    const validEnvs = environments.filter(env => env.name.trim());
    if (validEnvs.length === 0) {
      setError('At least one environment is required');
      return;
    }

    setError('');
    setIsCreating(true);

    try {
      const projectId = await createProject(Number(orgId), {
        name: projectName,
        color: projectColor,
        flagKeyStyle: 'Kebab',
        environments: validEnvs.map((env, i) => ({
          name: env.name,
          color: env.color,
          sortOrder: i,
        })),
      });

      toast({
        title: 'Project created',
        description: `${projectName} has been created with ${validEnvs.length} environment(s).`,
        variant: 'success',
      });

      resetForm();
      onOpenChange(false);

      if (onSuccess) {
        onSuccess();
      }

      void navigate(`/orgs/${orgId}/projects/${projectId}/flags`);
    } catch (err) {
      if (err instanceof ApiError) {
        setError(err.message);
      } else {
        setError('Failed to create project');
      }
    } finally {
      setIsCreating(false);
    }
  };

  return (
    <Dialog open={open} onOpenChange={(isOpen) => {
      if (!isOpen) resetForm();
      onOpenChange(isOpen);
    }}>
      <DialogContent className="max-w-lg">
        {step === 1 ? (
          <form onSubmit={handleNext}>
            <DialogHeader>
              <DialogTitle>Create Project</DialogTitle>
              <DialogDescription>
                Set up a new project for your feature flags.
              </DialogDescription>
            </DialogHeader>

            <div className="space-y-4 py-4">
              {error && (
                <Alert variant="destructive">
                  <AlertDescription>{error}</AlertDescription>
                </Alert>
              )}

              <div className="space-y-2">
                <Label htmlFor="projectName">Project Name</Label>
                <Input
                  id="projectName"
                  placeholder="My Project"
                  value={projectName}
                  onChange={(e) => { handleNameChange(e.target.value); }}
                  required
                />
              </div>

              <div className="space-y-2">
                <Label>Project Color</Label>
                <ColorPicker
                  value={projectColor}
                  onChange={setProjectColor}
                  projectName={projectName}
                />
              </div>
            </div>

            <DialogFooter>
              <Button type="button" variant="outline" onClick={() => { onOpenChange(false); }}>
                Cancel
              </Button>
              <Button type="submit" className="bg-primary hover:bg-primary-dark">
                Continue
              </Button>
            </DialogFooter>
          </form>
        ) : (
          <form ref={step2FormRef} onSubmit={handleSubmit}>
            <DialogHeader>
              <DialogTitle>Add Environments</DialogTitle>
              <DialogDescription>
                Configure the environments for {projectName}.
              </DialogDescription>
            </DialogHeader>

            <div className="space-y-4 py-4">
              {error && (
                <Alert variant="destructive">
                  <AlertDescription>{error}</AlertDescription>
                </Alert>
              )}

              <div className="flex items-center justify-between">
                <p className="text-sm text-muted-foreground">
                  At least one environment is required.
                </p>
                <Button
                  type="button"
                  variant="ghost"
                  size="sm"
                  onClick={addEnvironment}
                  className="h-8 text-xs"
                >
                  <Plus className="w-3 h-3" />
                  Add
                </Button>
              </div>

              <div className="space-y-2">
                {environments.map((env, index) => (
                  // eslint-disable-next-line react-x/no-array-index-key -- ephemeral list without stable IDs
                  <div key={index} className="flex gap-2 items-center">
                    <Select value={env.color} onValueChange={(color) => { updateEnvironmentColor(index, color); }}>
                      <SelectTrigger className="w-28">
                        <SelectValue>
                          <div className="flex items-center gap-2">
                            <div
                              className="w-3 h-3 rounded-[2px]"
                              style={{ backgroundColor: env.color }}
                            />
                            {COLOR_OPTIONS.find(c => c.value === env.color)?.label}
                          </div>
                        </SelectValue>
                      </SelectTrigger>
                      <SelectContent>
                        {COLOR_OPTIONS.map((color) => (
                          <SelectItem key={color.value} value={color.value}>
                            <div className="flex items-center gap-2">
                              <div
                                className="w-3 h-3 rounded-[2px]"
                                style={{ backgroundColor: color.value }}
                              />
                              {color.label}
                            </div>
                          </SelectItem>
                        ))}
                      </SelectContent>
                    </Select>
                    <div className="flex-1">
                      <Input
                        placeholder="Environment name"
                        value={env.name}
                        onChange={(e) => { updateEnvironmentName(index, e.target.value); }}
                        className="h-9"
                      />
                    </div>
                    <Button
                      type="button"
                      variant="ghost"
                      size="icon"
                      onClick={() => { removeEnvironment(index); }}
                      disabled={environments.length <= 1}
                      className="h-9 w-9 text-muted-foreground hover:text-destructive"
                    >
                      <X className="w-4 h-4" />
                    </Button>
                  </div>
                ))}
              </div>
            </div>

            <DialogFooter>
              <Button type="button" variant="outline" onClick={() => { setStep(1); }}>
                Back
              </Button>
              <Button type="submit" className="bg-primary hover:bg-primary-dark" disabled={isCreating}>
                {isCreating ? 'Creating...' : 'Create Project'}
              </Button>
            </DialogFooter>
          </form>
        )}
      </DialogContent>
    </Dialog>
  );
}
