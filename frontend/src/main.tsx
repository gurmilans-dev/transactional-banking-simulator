import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
// Fonts are bundled and served from the application's own origin: no request to a font service,
// and a strict Content-Security-Policy needs no exception for them.
import '@fontsource-variable/bricolage-grotesque';
import '@fontsource-variable/figtree';
import '@fontsource/ibm-plex-mono/400.css';
import '@fontsource/ibm-plex-mono/500.css';
import { App } from './App';
import './index.css';

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <App />
  </StrictMode>,
);
