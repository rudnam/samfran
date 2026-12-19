const { test, expect, signUp } = require('./fixtures');

/** Adds a been-there place with four stars, through the form, and opens it. */
async function addPlace(page, name) {
  await page.getByRole('link', { name: 'Add a place' }).first().click();
  await page.getByLabel('Name', { exact: true }).fill(name);
  await page.getByRole('button', { name: '4 stars' }).click();
  await page.getByRole('button', { name: 'Add', exact: true }).click();
  await expect(page.getByRole('heading', { name })).toBeVisible();
}

// Opening the app again starts on what it showed last time (web/src/kept.ts),
// and asks the server meanwhile.
test('opening the app again shows the last list before the server answers', async ({ page }) => {
  await signUp(page);
  await addPlace(page, 'Taco Loco');
  await page.goto('/app/');
  await expect(page.getByText('Taco Loco')).toBeVisible();

  // Hold every API request until the list is already on screen.
  const held = [];
  let holding = true;
  await page.route('**/api/**', (route) => (holding ? held.push(route) : route.continue()));
  await page.reload();
  await expect(page.getByRole('heading', { name: 'Our places' })).toBeVisible();
  await expect(page.getByText('Taco Loco')).toBeVisible();
  await expect.poll(() => held.length).toBeGreaterThan(0);

  // Then the server answers, and the list carries on as before.
  holding = false;
  for (const r of held) await r.continue();
  await expect(page.getByText('Taco Loco')).toBeVisible();
});

test('stars change on the tap, and go back if saving fails', async ({ page }) => {
  await signUp(page);
  await addPlace(page, 'Ramen Ten');
  await expect(page.getByRole('button', { name: '4 stars' })).toHaveAttribute('aria-pressed', 'true');

  // The save is held: the stars have moved already.
  let release;
  const saved = new Promise((r) => (release = r));
  await page.route('**/api/places/*/rating', async (route) => {
    await saved;
    await route.fulfill({ status: 409, contentType: 'application/json', body: JSON.stringify({ error: 'Try again in a moment.' }) });
  });
  await page.getByRole('button', { name: '2 stars' }).click();
  await expect(page.getByRole('button', { name: '2 stars' })).toHaveAttribute('aria-pressed', 'true');

  // It fails: back to four, and why, under the stars.
  release();
  await expect(page.getByRole('button', { name: '4 stars' })).toHaveAttribute('aria-pressed', 'true');
  await expect(page.getByText('Try again in a moment.')).toBeVisible();

  // Saving works again: the new rating stays.
  await page.unroute('**/api/places/*/rating');
  await page.getByRole('button', { name: '5 stars' }).click();
  await expect(page.getByRole('button', { name: '5 stars' })).toHaveAttribute('aria-pressed', 'true');
  await expect(page.getByText('Try again in a moment.')).toHaveCount(0);
  await page.reload();
  await expect(page.getByRole('button', { name: '5 stars' })).toHaveAttribute('aria-pressed', 'true');
});

test('signing out forgets what was kept', async ({ page }) => {
  await signUp(page);
  await expect.poll(() => page.evaluate(() => localStorage.getItem('samfran:answers'))).not.toBeNull();

  await page.getByRole('link', { name: 'Us', exact: true }).click();
  await page.getByRole('button', { name: 'Sign out' }).click();
  await expect(page.getByRole('heading', { name: 'Sign in' })).toBeVisible();
  expect(await page.evaluate(() => [localStorage.getItem('samfran:me'), localStorage.getItem('samfran:answers')])).toEqual([null, null]);

  await page.reload();
  await expect(page.getByRole('heading', { name: 'Sign in' })).toBeVisible();
});
