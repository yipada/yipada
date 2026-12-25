import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import './index.css'
import App from './App.tsx'
import { ThemeProvider } from './lib/theme-context'
import { ErrorBoundary } from './components/ErrorBoundary'

// Handle chunk load failures after new deployments.
// When Vite's dynamic import fails (old chunk hash no longer exists),
// reload the page once to get the updated index.html with correct refs.
window.addEventListener('vite:preloadError', () => {
  const reloaded = sessionStorage.getItem('chunk-reload');
  if (!reloaded) {
    sessionStorage.setItem('chunk-reload', String(Date.now()));
    window.location.reload();
  }
});

// Clear the loop-guard flag once the page has been alive long enough to
// trust that the reload succeeded. A synchronous removeItem here would
// defeat the guard immediately after the reload fires.
setTimeout(() => sessionStorage.removeItem('chunk-reload'), 10_000);

const rootElement = document.getElementById('root');
if (!rootElement) {
  throw new Error('Root element not found');
}

createRoot(rootElement).render(
  <StrictMode>
    <ErrorBoundary>
      <ThemeProvider>
        <App />
      </ThemeProvider>
    </ErrorBoundary>
  </StrictMode>,
)
