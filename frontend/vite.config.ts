import tailwindcss from '@tailwindcss/vite';
import react from '@vitejs/plugin-react';
import { defineConfig } from 'vitest/config';

// The browser talks only to the Vite dev server (same origin, ADR-0014): /api is forwarded to the
// backend. The Origin header is kept as the browser sent it, http://localhost:<port>, which must be
// the origin the backend allows on refresh and logout (BANKINGSIM_ALLOWED_ORIGIN, default port 5173).
// strictPort: if the port is taken, fail instead of silently moving to another origin.
// BANKINGSIM_API_URL points the proxy at a backend on another port (a second stack for the tests).
export default defineConfig({
  plugins: [react(), tailwindcss()],
  server: {
    port: Number(process.env.BANKINGSIM_WEB_PORT ?? 5173),
    strictPort: true,
    proxy: {
      '/api': { target: process.env.BANKINGSIM_API_URL ?? 'http://localhost:8080', changeOrigin: false },
    },
  },
  test: {
    environment: 'node',
    include: ['src/**/*.test.ts'],
  },
});
