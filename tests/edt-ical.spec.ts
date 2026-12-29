import { test, expect, request, APIRequestContext } from '@playwright/test';

/**
 * Export iCalendar (.ics) de l'emploi du temps (ligne PRONOTE 96).
 *
 * Convention de la suite : ce fichier est prévu pour open-ent-mods/tests/ (à côté de
 * edt-react.spec.ts) ; lancer avec --workers=1 et le fichier d'environnement du compte
 * enseignant (.env.morlaix.example) chargé.
 *
 * Vérifie : téléchargement par le bouton « Exporter (.ics) », contenu VCALENDAR (fuseau
 * Europe/Paris, un VEVENT par cours) et refus 403 pour l'emploi du temps d'un autre usager.
 */

const BASE = process.env.ENT_URL || 'http://localhost:8090';
const TEACHER = { email: process.env.ENT_USER || 'fathallah.adams001', password: process.env.ENT_PASSWORD || 'kwm6twgb' };
const SID = process.env.EDT_STRUCTURE_ID || '3cc18574-3886-4244-bb7a-cf4fa695551a';

async function loginApi(): Promise<APIRequestContext> {
  const api = await request.newContext({ baseURL: BASE });
  const resp = await api.post('/auth/login', { form: TEACHER });
  expect([200, 302]).toContain(resp.status());
  return api;
}

test('le bouton « Exporter (.ics) » télécharge un fichier iCalendar valide', async ({ browser }) => {
  test.setTimeout(90000);
  const api = await loginApi();
  const state = await api.storageState();
  await api.dispose();
  const ctx = await browser.newContext({ storageState: state, acceptDownloads: true });
  const page = await ctx.newPage();
  await page.goto(`${BASE}/edt`, { waitUntil: 'domcontentloaded' });
  await expect(page.getByRole('heading', { name: 'Emploi du temps' }).last()).toBeVisible({ timeout: 30000 });

  const [download] = await Promise.all([
    page.waitForEvent('download', { timeout: 30000 }),
    page.getByTestId('edt-ical-export').click(),
  ]);
  expect(download.suggestedFilename()).toBe('emploi-du-temps.ics');
  const path = await download.path();
  const content = (await import('fs')).readFileSync(path!, 'utf-8');
  expect(content.startsWith('BEGIN:VCALENDAR\r\n')).toBe(true);
  expect(content).toContain('BEGIN:VTIMEZONE\r\nTZID:Europe/Paris');
  expect(content.trimEnd().endsWith('END:VCALENDAR')).toBe(true);
  // Chaque VEVENT ouvert est refermé.
  expect((content.match(/BEGIN:VEVENT/g) || []).length).toBe((content.match(/END:VEVENT/g) || []).length);
  await ctx.close();
});

test('API : en-têtes de la réponse et plage invalide', async () => {
  const api = await loginApi();
  const ok = await api.get(`/edt/ical?structureId=${SID}&start=2025-09-01&end=2025-09-07`);
  expect(ok.status()).toBe(200);
  expect(ok.headers()['content-type']).toContain('text/calendar');
  expect(ok.headers()['content-disposition']).toContain('emploi-du-temps.ics');
  // Plage de plus de 366 jours : refusée.
  expect((await api.get(`/edt/ical?structureId=${SID}&start=2020-01-01&end=2025-01-01`)).status()).toBe(400);
  await api.dispose();
});

test('API : l\'emploi du temps d\'un autre usager est refusé (403)', async () => {
  const api = await loginApi();
  const resp = await api.get(`/edt/ical?structureId=${SID}&start=2025-09-01&end=2025-09-07&studentId=00000000-0000-0000-0000-000000000000`);
  expect(resp.status()).toBe(403);
  await api.dispose();
});
