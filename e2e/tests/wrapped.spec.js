const { test, expect, signUp } = require('./fixtures');

// The song under the year's recap: uploaded on a page no link leads to.
test('upload the recap’s song and move where it starts', async ({ page }) => {
  await signUp(page);
  await page.goto('/app/#/wrapped/music');
  await expect(page.getByRole('heading', { name: /^Music for \d{4}$/ })).toBeVisible();
  await expect(page.getByText('No song yet.')).toBeVisible();

  // An MP3 starts with its tags ("ID3").
  const song = Buffer.concat([Buffer.from('ID3\x04\x00\x00\x00\x00\x00\x00'), Buffer.alloc(4096, 0x55)]);
  await page.getByLabel('Song (MP3 or M4A)').setInputFiles({ name: 'song.mp3', mimeType: 'audio/mpeg', buffer: song });
  await page.getByLabel('Start from (minutes:seconds)').fill('0:42');
  await page.getByRole('button', { name: 'Save' }).click();
  await expect(page.getByText('A song is uploaded. It starts at 0:42.')).toBeVisible();

  // Only the start moves, without sending the song again.
  await page.getByLabel('Song (MP3 or M4A)').setInputFiles([]);
  await page.getByLabel('Start from (minutes:seconds)').fill('1:05');
  await page.getByRole('button', { name: 'Save' }).click();
  await expect(page.getByText('A song is uploaded. It starts at 1:05.')).toBeVisible();
});
