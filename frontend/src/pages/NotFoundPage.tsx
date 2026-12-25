import { Link } from 'react-router-dom';
import { Button } from '@/components/ui/button';
import { Card, CardContent } from '@/components/ui/card';
import { FileText } from 'lucide-react';

export function NotFoundPage() {
  return (
    <div className="min-h-screen bg-background flex items-center justify-center px-6">
      <Card className="max-w-lg w-full border-border/50">
        <CardContent className="pt-12 pb-10 text-center">
          {/* Large 404 */}
          <h1 className="text-7xl font-semibold leading-none text-foreground mb-4">
            <span aria-hidden="true" className="text-primary">&gt;</span>404
          </h1>

          {/* Heading */}
          <h2 className="text-lg font-semibold text-foreground mb-2">
            Flag Not Found
          </h2>

          {/* Subtext */}
          <p className="text-sm text-muted-foreground mb-8">
            This page doesn't exist<br />
            ...and there's no feature flag to bring it back.
          </p>

          {/* Button */}
          <Button asChild>
            <Link to="/">
              <FileText className="h-4 w-4" />
              Go to Dashboard
            </Link>
          </Button>
        </CardContent>
      </Card>
    </div>
  );
}
