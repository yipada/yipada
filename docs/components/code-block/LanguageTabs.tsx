'use client';

import { useState, useEffect, createContext, use, type ReactNode } from 'react';

type Language = 'javascript' | 'java' | 'curl' | 'python' | 'go';

interface LanguageContextType {
  language: Language;
  updateLanguage: (lang: Language) => void;
}

const LanguageContext = createContext<LanguageContextType | undefined>(undefined);

const STORAGE_KEY = 'yipada-docs-language';
const LANGUAGES: Language[] = ['javascript', 'java', 'curl', 'python', 'go'];

export function LanguageProvider({ children }: { children: ReactNode }) {
  // Always start with the same server-safe default, then sync from localStorage
  // after mount. Reading localStorage during render (or swapping the tree on a
  // `mounted` flag) diverges server/client and corrupts useId-based hydration.
  const [language, setLanguage] = useState<Language>('javascript');

  useEffect(() => {
    const stored = localStorage.getItem(STORAGE_KEY);
    if (stored && LANGUAGES.includes(stored as Language)) {
      // eslint-disable-next-line react-hooks/set-state-in-effect -- one-time load of persisted preference after mount
      setLanguage(stored as Language);
    }
  }, []);

  const updateLanguage = (lang: Language) => {
    setLanguage(lang);
    localStorage.setItem(STORAGE_KEY, lang);
  };

  return (
    <LanguageContext value={{ language, updateLanguage }}>
      {children}
    </LanguageContext>
  );
}

export function useLanguage() {
  const context = use(LanguageContext);
  if (context === undefined) {
    throw new Error('useLanguage must be used within a LanguageProvider');
  }
  return context;
}

interface LanguageTabsProps {
  children: {
    javascript?: ReactNode;
    java?: ReactNode;
    curl?: ReactNode;
    python?: ReactNode;
    go?: ReactNode;
  };
}

const languageLabels: Record<Language, string> = {
  javascript: 'JavaScript',
  java: 'Java',
  curl: 'cURL',
  python: 'Python',
  go: 'Go',
};

export function LanguageTabs({ children }: LanguageTabsProps) {
  const { language, updateLanguage } = useLanguage();
  const availableLanguages = Object.keys(children).filter(
    (lang) => children[lang as Language] !== undefined
  ) as Language[];

  // If current language isn't available, use the first available
  const activeLanguage = availableLanguages.includes(language)
    ? language
    : availableLanguages[0];

  return (
    <div className="my-4">
      <div className="flex border-b border-fd-border">
        {availableLanguages.map((lang) => (
          <button
            key={lang}
            onClick={() => updateLanguage(lang)}
            className={`px-4 py-2 text-sm font-medium transition-colors ${
              activeLanguage === lang
                ? 'text-fd-foreground border-b-2 border-brand-signal'
                : 'text-fd-muted-foreground hover:text-fd-foreground'
            }`}
          >
            {languageLabels[lang]}
          </button>
        ))}
      </div>
      <div className="mt-4" key={activeLanguage}>{children[activeLanguage]}</div>
    </div>
  );
}
