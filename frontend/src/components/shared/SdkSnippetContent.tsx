import { CodeSnippet } from '@/components/onboarding/CodeSnippet';
import type { SdkLanguage, SdkSnippets } from '@/lib/sdk-snippets';

interface SdkSnippetContentProps {
  language: SdkLanguage;
  snippets: SdkSnippets;
}

export function SdkSnippetContent({ language, snippets }: SdkSnippetContentProps) {
  return (
    <div className="space-y-4">
      <div className="space-y-2">
        <h4 className="text-sm font-medium">1. Install the SDK</h4>
        <CodeSnippet
          code={snippets.install}
          language={language === 'java' ? 'xml' : 'bash'}
        />
      </div>

      <div className="space-y-2">
        <h4 className="text-sm font-medium">2. Initialize the client</h4>
        <CodeSnippet
          code={snippets.initialize}
          language={language}
        />
      </div>

      <div className="space-y-2">
        <h4 className="text-sm font-medium">3. Evaluate your flag</h4>
        <CodeSnippet
          code={snippets.evaluate}
          language={language}
        />
      </div>
    </div>
  );
}
