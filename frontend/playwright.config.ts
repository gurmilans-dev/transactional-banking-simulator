import { defineConfig, devices } from '@playwright/test';

// The demo, end to end, in a real browser. It needs the running stack: the backend with the demo
// profile (infra/scripts/run-demo-backend.sh) and the Vite dev server. It is not part of `npm test`.
export default defineConfig({
  testDir: 'e2e',
  timeout: 60_000,
  fullyParallel: false,
  workers: 1,
  reporter: [['list']],
  use: {
    baseURL: process.env.BANKINGSIM_E2E_URL ?? 'http://localhost:5173',
    trace: 'retain-on-failure',
    screenshot: 'only-on-failure',
  },
  projects: [{ name: 'chromium', use: { ...devices['Desktop Chrome'] } }],
});
