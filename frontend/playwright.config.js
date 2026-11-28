// Playwright config: starts the React dev server itself and runs the tests in Chromium.
// The Spring Boot backend is NOT needed: the tests fake the /api calls (see e2e/prompt-scan.spec.js).
const { defineConfig, devices } = require('@playwright/test');

module.exports = defineConfig({
  testDir: './e2e',
  timeout: 30000,
  retries: 0,
  reporter: [['list']],
  use: {
    baseURL: 'http://localhost:3000',
    trace: 'retain-on-failure',
  },
  projects: [{ name: 'chromium', use: { ...devices['Desktop Chrome'] } }],
  webServer: {
    command: 'npm start',
    url: 'http://localhost:3000',
    reuseExistingServer: true,
    timeout: 180000,
    env: { BROWSER: 'none', PORT: '3000' },
  },
});
