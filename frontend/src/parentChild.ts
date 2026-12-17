/**
 * Enfant consulté par un parent, partagé entre toutes les applications de l'ENT.
 *
 * Un parent choisit un enfant une fois — dans le tableau de bord ou dans n'importe quelle
 * application qui suit ce contrat — et les autres l'affichent d'office, sans reconnexion.
 * Même contrat dans le tableau de bord (`contexts/parent-child`), le cahier de textes, l'emploi du
 * temps, les présences et les compétences :
 *
 * - `localStorage['openent_parent_selected_child']` : l'identifiant de l'enfant, lu de façon
 *   synchrone au premier affichage (toutes les applications sont servies sur le même domaine) ;
 * - préférence usager `parentChild` (`/userbook/preference/parentChild`) : `{ childId, structureId }`,
 *   qui suit le compte d'un appareil à l'autre. Clé sans point ni tiret : l'annuaire retire les
 *   caractères non alphanumériques des noms de préférence.
 *
 * Toute lecture échoue en silence : sans choix mémorisé, l'application prend le premier enfant.
 */

export const PARENT_CHILD_STORAGE_KEY = 'openent_parent_selected_child';
export const PARENT_CHILD_PREFERENCE = 'parentChild';

export interface SharedChildChoice {
  childId: string;
  structureId?: string;
}

/** Choix mémorisé sur ce navigateur, sans attendre le réseau. */
export function readCachedChild(): string | null {
  try {
    return localStorage.getItem(PARENT_CHILD_STORAGE_KEY);
  } catch {
    return null;
  }
}

/** Choix enregistré sur le compte (autre appareil, autre navigateur). */
export async function readPreferredChild(): Promise<SharedChildChoice | null> {
  try {
    const res = await fetch(`/userbook/preference/${PARENT_CHILD_PREFERENCE}`, { credentials: 'include' });
    if (!res.ok) return null;
    const data = (await res.json()) as { preference?: string | null };
    if (!data?.preference) return null;
    const parsed = JSON.parse(data.preference) as Partial<SharedChildChoice>;
    return typeof parsed?.childId === 'string' && parsed.childId ? { childId: parsed.childId, structureId: parsed.structureId } : null;
  } catch {
    return null;
  }
}

function xsrfToken(): string | undefined {
  const match = /(?:^|;\s*)XSRF-TOKEN=([^;]*)/.exec(typeof document === 'undefined' ? '' : document.cookie);
  return match ? decodeURIComponent(match[1]) : undefined;
}

/** Mémorise le choix du parent, pour ce navigateur et pour le compte. */
export function rememberChild(choice: SharedChildChoice): void {
  try {
    localStorage.setItem(PARENT_CHILD_STORAGE_KEY, choice.childId);
  } catch {
    /* navigation privée : le choix vaut pour la page */
  }
  const xsrf = xsrfToken();
  void fetch(`/userbook/preference/${PARENT_CHILD_PREFERENCE}`, {
    method: 'PUT',
    credentials: 'include',
    headers: { 'Content-Type': 'application/json', ...(xsrf ? { 'X-XSRF-TOKEN': xsrf } : {}) },
    body: JSON.stringify(choice),
  }).catch(() => undefined);
}

/** L'enfant à afficher : le choix partagé s'il fait partie de la liste, sinon le premier. */
export function pickChild<T extends { id: string }>(children: T[], preferred: string | null | undefined): string {
  if (preferred && children.some((c) => c.id === preferred)) return preferred;
  return children[0]?.id ?? '';
}
