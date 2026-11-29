/**
 * Locale de formatage des dates, alignée sur la langue de la session ENT.
 *
 * L'emploi du temps formatait ses dates en `'fr'` / `'fr-FR'` en dur, ou avec `i18n.language`,
 * qui reste « fr » (langue d'initialisation d'i18next : les libellés viennent du serveur, déjà
 * dans la langue du compte) : une session anglaise lisait « Lundi 30/11 » au-dessus d'une
 * interface traduite. La langue vient de `useEdificeClient().currentLanguage` (préférence du
 * compte) et est posée par `Root` avant le rendu des écrans. Même principe que l'agenda.
 */

/** Hors anglais américain, dates au format jour/mois (« en-GB ») comme le reste des données. */
const LOCALE_BY_LANGUAGE: Record<string, string> = {
  fr: 'fr-FR',
  en: 'en-GB',
  es: 'es-ES',
  de: 'de-DE',
  it: 'it-IT',
  pt: 'pt-PT',
};

export const DEFAULT_LOCALE = 'fr-FR';

let current = DEFAULT_LOCALE;

/** Fixe la locale depuis le code de langue de la session ; vide = session pas encore chargée. */
export function setLanguage(language?: string | null): void {
  const code = String(language ?? '').trim();
  if (!code) return;
  current = code.includes('-') ? code : (LOCALE_BY_LANGUAGE[code.toLowerCase()] ?? code);
}

/** Locale de formatage courante, à passer aux `toLocale*String` et à `Intl`. */
export function dateLocale(): string {
  return current;
}

/** Première lettre en capitale (« lundi 30/11 » → « Lundi 30/11 »), rendu français d'origine. */
export const capitalize = (s: string): string => s.charAt(0).toUpperCase() + s.slice(1);
