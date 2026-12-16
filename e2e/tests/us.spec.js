const { test, expect, signUp, uniqueEmail, PASSWORD } = require('./fixtures');

test('invite your partner, who then sees and rates the same places', async ({ page, browser }) => {
  await signUp(page);
  await page.getByRole('link', { name: 'Us', exact: true }).click();
  await page.getByRole('textbox', { name: 'Your name' }).fill('Fran');
  await page.getByRole('button', { name: 'Save' }).click();
  await expect(page.getByText('Saved.')).toBeVisible();

  await page.getByRole('button', { name: 'Create invite link' }).click();
  const link = await page.getByLabel('Invite link').inputValue();
  expect(link).toMatch(/\/join\/[\w-]+$/);
  await page.reload();
  await expect(page.getByRole('list', { name: 'Recent changes' })).toContainText('You made an invite link');

  const res = await page.request.post('/api/places', { data: { name: 'Gyoza Komachi', visit: { visited_on: '2026-11-01' }, stars: 4 } });
  expect(res.status()).toBe(201);

  // The partner taps the link, signs up with any email, and lands in the same space.
  const other = await browser.newContext();
  const sam = await other.newPage();
  await sam.goto(link);
  await expect(sam.getByRole('status')).toHaveText('Fran invited you to SamFran. Create your account to join.');
  await expect(sam.getByRole('heading', { name: 'Create an account' })).toBeVisible();
  await sam.getByLabel('Email').fill(uniqueEmail());
  await sam.getByLabel('Password').fill(PASSWORD);
  await sam.getByRole('button', { name: 'Create account' }).click();
  await expect(sam.getByRole('heading', { name: 'Our places' })).toBeVisible();
  await sam.getByRole('link', { name: /Gyoza Komachi/ }).click();
  await expect(sam.getByText('Not rated yet')).toHaveCount(0);
  await expect(sam.locator('.rating-row').nth(1)).toContainText('Fran'); // Fran's rating, by name
  await sam.getByRole('button', { name: '5 stars' }).click();
  await expect(sam.getByRole('button', { name: '5 stars' })).toHaveAttribute('aria-pressed', 'true');
  await other.close();

  await page.getByRole('link', { name: 'Places' }).click();
  await expect(page.getByRole('list', { name: 'Been there' })).toContainText('F ★4');
  await page.reload();
  // What Sam did since Fran last looked: a dot on the Us tab, and "New" beside it there.
  await expect(page.getByRole('img', { name: /new change/ })).toBeVisible();
  await page.getByRole('link', { name: 'Us', exact: true }).click();
  await expect(page.getByRole('list', { name: 'Recent changes' }).getByRole('listitem').first()).toContainText('New');
  await expect(page.getByRole('img', { name: /new change/ })).toHaveCount(0);
  await expect(page.getByRole('list', { name: 'Members' }).getByRole('listitem')).toHaveCount(2);
});

test('a new space picks what it uses, invites, and changes it later from Us', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  const shot = (label) => page.screenshot({ path: test.info().outputPath(`${label}.png`), fullPage: true, animations: 'disabled' });
  await page.goto('/app/');
  await page.getByRole('button', { name: 'New here? Create an account' }).click();
  await page.getByLabel('Email').fill(uniqueEmail());
  await page.getByLabel('Password').fill(PASSWORD);
  await page.getByRole('button', { name: 'Create account' }).click();

  // What you'll use: Places always, Ride alarm on, Shifts and Locked apps off until picked.
  await expect(page.getByRole('heading', { name: 'What will you two use?' })).toBeVisible();
  await expect(page.getByRole('navigation', { name: 'Sections' })).toHaveCount(0);
  await expect(page.getByRole('switch', { name: /^Places/ })).toBeDisabled();
  await expect(page.getByRole('switch', { name: /^Ride alarm/ })).toBeChecked();
  await expect(page.getByRole('switch', { name: /^Shifts/ })).not.toBeChecked();
  await page.getByRole('switch', { name: /^Locked apps/ }).check();
  await shot('setup-1-features');
  await page.getByRole('button', { name: 'Continue' }).click();

  // Then the invite, with the link ready to send; it doesn't expire.
  await expect(page.getByRole('heading', { name: 'Invite your partner' })).toBeVisible();
  await page.getByRole('button', { name: 'Create invite link' }).click();
  await expect(page.getByLabel('Invite link')).toHaveValue(/\/join\/[\w-]+$/);
  await expect(page.getByText('Works once.')).toBeVisible();
  await shot('setup-2-invite');
  await page.getByRole('button', { name: 'Done' }).click();

  // The tabs are the ones picked; a hidden one's address shows Places.
  await expect(page.getByRole('heading', { name: 'Our places' })).toBeVisible();
  const tabs = page.getByRole('navigation', { name: 'Sections' });
  await expect(tabs.getByRole('link')).toHaveText(['Places', 'Ride', 'Us']);
  await page.goto('/app/#/shifts');
  await expect(page.getByRole('heading', { name: 'Our places' })).toBeVisible();

  // Later: Us › Features. Turning Shifts on brings its tab back, and the history says who did it.
  await tabs.getByRole('link', { name: 'Us', exact: true }).click();
  await expect(page.getByRole('link', { name: /^Features/ })).toContainText('Places, Ride alarm, Locked apps');
  await shot('us-features-row');
  await page.getByRole('link', { name: /^Features/ }).click();
  await page.getByRole('switch', { name: /^Shifts/ }).check();
  await expect(tabs.getByRole('link')).toHaveText(['Places', 'Shifts', 'Ride', 'Us']);
  await shot('features');
  await page.reload();
  await expect(page.getByRole('switch', { name: /^Shifts/ })).toBeChecked();
  await page.getByRole('link', { name: 'Us' }).first().click();
  await expect(page.getByRole('list', { name: 'Recent changes' })).toContainText('You turned on Shifts');
});
