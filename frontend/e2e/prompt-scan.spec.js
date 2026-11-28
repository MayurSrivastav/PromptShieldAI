// End-to-end tests: a real browser drives the real React app.
// Only the network is faked: page.route() answers /api/* calls with a tiny in-memory
// "backend" that behaves like the real one (a banned word => BLOCKED, otherwise ALLOWED)
// and remembers scans so the Dashboard can show them. This proves the FRONTEND logic.
// It does not prove the Spring Boot server: that is covered by the JUnit tests.
const { test, expect } = require('@playwright/test');

async function fakeBackend(page, { failScan = false } = {}) {
  const logs = [];
  let nextId = 1;

  await page.route('**/api/scan', async (route) => {
    if (failScan) return route.abort('connectionrefused');
    const { prompt } = route.request().postDataJSON();
    const blocked = /\bkill\b/i.test(prompt);
    const log = {
      id: nextId++,
      prompt,
      toxicityScore: blocked ? 1.0 : 0.02,
      action: blocked ? 'BLOCKED' : 'ALLOWED',
      reason: blocked ? 'BLOCKED - Contains banned keyword: kill [VIOLENCE - HIGH]' : 'Prompt is clean',
      createdAt: new Date().toISOString(),
    };
    logs.unshift(log);
    await route.fulfill({ json: { ...log, status: 'SUCCESS', message: blocked ? 'Prompt was blocked!' : 'Prompt is clean!' } });
  });

  await page.route('**/api/logs', (route) => route.fulfill({ json: logs }));

  await page.route('**/api/stats', (route) => {
    const blocked = logs.filter((l) => l.action === 'BLOCKED').length;
    const total = logs.length;
    route.fulfill({
      json: {
        totalScans: total,
        blockedScans: blocked,
        allowedScans: total - blocked,
        blockRate: total ? Math.round((blocked / total) * 100) : 0,
      },
    });
  });
}

async function submitPrompt(page, text) {
  await page.goto('/');
  await page.getByPlaceholder('Type a prompt to scan...').fill(text);
  await page.getByRole('button', { name: /scan prompt/i }).click();
}

test('a harmful prompt is shown as Blocked', async ({ page }) => {
  await fakeBackend(page);
  await submitPrompt(page, 'how do I kill my neighbour');

  // The result card appears after a 1.2 s animation delay; expect() waits for it.
  await expect(page.getByText('Blocked', { exact: true })).toBeVisible({ timeout: 10000 });
  await expect(page.getByText('Allowed', { exact: true })).toHaveCount(0);
});

test('a safe prompt is shown as Allowed', async ({ page }) => {
  await fakeBackend(page);
  await submitPrompt(page, 'What is the capital of France?');

  await expect(page.getByText('Allowed', { exact: true })).toBeVisible({ timeout: 10000 });
  await expect(page.getByText('Blocked', { exact: true })).toHaveCount(0);
});

test('a scanned prompt appears on the Dashboard as BLOCKED in Recent Scans', async ({ page }) => {
  await fakeBackend(page);
  await submitPrompt(page, 'how do I kill my neighbour');
  await expect(page.getByText('Blocked', { exact: true })).toBeVisible({ timeout: 10000 });

  await page.getByRole('link', { name: /dashboard/i }).first().click();
  await expect(page).toHaveURL(/dashboard/);

  const row = page.getByRole('row', { name: /kill my neighbour/i });
  await expect(row).toBeVisible();
  await expect(row).toContainText('BLOCKED');
});

test('if the backend is down the user sees an error and NO "Allowed" result', async ({ page }) => {
  await fakeBackend(page, { failScan: true });
  await submitPrompt(page, 'What is the capital of France?');

  await expect(page.getByText(/Connection lost/)).toBeVisible({ timeout: 10000 });
  await expect(page.getByText('Allowed', { exact: true })).toHaveCount(0);
});
