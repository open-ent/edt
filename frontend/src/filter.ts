// Sélection des classes, groupes et enseignants dont on affiche l'emploi du temps — mêmes règles
// que l'IHM AngularJS (public/ts/controllers/main.ts, syncCourses / dropGroup) :
//  1. sélectionner une classe y ajoute ses groupes (demi-groupes, options), pour voir AUSSI les
//     cours de ces groupes ;
//  2. un groupe ainsi ajouté peut être retiré à la main ; ce retrait tient tant que la classe reste
//     sélectionnée ;
//  3. le filtre envoyé est l'UNION des classes, groupes et enseignants retenus.

import type { CoursesFilter, Group } from './api';

/** Groupes rattachés à chaque classe, ex. 401 → [401 grp A, 401 grp B, Latin]. */
export type SubGroups = Map<string, Array<{ id: string; name: string }>>;

export interface Selection {
  /** Classes ou groupes choisis explicitement. */
  chosen: string[];
  /** Groupes retirés à la main alors que leur classe est choisie. */
  removed: string[];
  /** Enseignants dont on affiche aussi les cours. */
  teacherIds: string[];
}

export const EMPTY_SELECTION: Selection = { chosen: [], removed: [], teacherIds: [] };

/**
 * Classes et groupes effectivement affichés : les choix explicites, plus les groupes des classes
 * choisies, moins ceux retirés à la main. Ex. choix [401], groupes de 401 = [A, B], retiré [B]
 * → [401, A].
 */
export function effectiveGroupIds(selection: Selection, subGroups: SubGroups): string[] {
  const ids = new Set(selection.chosen);
  for (const classId of selection.chosen) {
    for (const g of subGroups.get(classId) ?? []) {
      if (!selection.removed.includes(g.id)) ids.add(g.id);
    }
  }
  return [...ids];
}

/** Bascule une classe ou un groupe dans la sélection. */
export function toggleGroup(selection: Selection, groupId: string, subGroups: SubGroups): Selection {
  const shown = effectiveGroupIds(selection, subGroups).includes(groupId);
  if (!shown) {
    // (Ré)ajout : choix explicite, et les groupes d'une classe rajoutée repartent tous affichés.
    const ofClass = (subGroups.get(groupId) ?? []).map((g) => g.id);
    return {
      ...selection,
      chosen: [...selection.chosen, groupId],
      removed: selection.removed.filter((id) => id !== groupId && !ofClass.includes(id)),
    };
  }
  if (selection.chosen.includes(groupId)) {
    return { ...selection, chosen: selection.chosen.filter((id) => id !== groupId) };
  }
  // Affiché seulement parce que sa classe est choisie : on le retire à la main.
  return { ...selection, removed: [...selection.removed, groupId] };
}

/** Toutes les classes et tous les groupes de l'établissement (« Tout sélectionner »). */
export const selectAll = (selection: Selection, groups: Group[]): Selection => ({
  ...selection,
  chosen: groups.map((g) => g.id),
  removed: [],
});

/** Classes avec leurs groupes, puis groupes communs à plusieurs classes, puis groupes sans classe. */
export interface NestedGroups {
  classes: Array<{ cls: Group; children: Group[] }>;
  shared: Group[];
  others: Group[];
}

/**
 * Range les groupes sous leur classe pour la barre latérale. Un groupe rattaché à UNE classe passe
 * dessous ; rattaché à plusieurs, il va dans `shared` (une seule pastille, pas de doublon) ; sans
 * classe, dans `others`. Un groupe lié mais absent du référentiel est construit à partir de son nom.
 * Ex. classes [4A, 4B], liens 4A → [Latin 4A4B, 4A grp 1], 4B → [Latin 4A4B], groupe libre « Chorale »
 * → 4A : [4A grp 1] ; shared : [Latin 4A4B] ; others : [Chorale].
 */
export function nestGroups(groups: Group[], links: SubGroups): NestedGroups {
  const byId = new Map(groups.map((g) => [g.id, g]));
  const classIds = new Set(groups.filter((g) => g.type_groupe === 0).map((g) => g.id));
  const parents = new Map<string, string[]>();
  for (const [classId, list] of links) {
    if (!classIds.has(classId)) continue;
    for (const g of list) parents.set(g.id, [...(parents.get(g.id) ?? []), classId]);
  }
  const named = new Map<string, string>();
  for (const list of links.values()) for (const g of list) named.set(g.id, g.name);
  const asGroup = (id: string): Group =>
    byId.get(id) ?? { id, name: named.get(id) ?? id, type_groupe: 1, color: undefined, isInCurrentTeacher: false };
  const byName = (a: Group, b: Group) => a.name.localeCompare(b.name, 'fr', { numeric: true });

  const childrenOf = new Map<string, Group[]>();
  const shared: Group[] = [];
  for (const [id, classes] of parents) {
    const group = asGroup(id);
    if (classes.length > 1) shared.push(group);
    else childrenOf.set(classes[0], [...(childrenOf.get(classes[0]) ?? []), group]);
  }
  const others = groups.filter((g) => g.type_groupe !== 0 && !parents.has(g.id));
  return {
    classes: groups.filter((g) => g.type_groupe === 0).map((cls) => ({ cls, children: (childrenOf.get(cls.id) ?? []).sort(byName) })),
    shared: shared.sort(byName),
    others,
  };
}

/** Aucune classe ni aucun groupe (« Tout désélectionner ») ; les enseignants restent. */
export const deselectAll = (selection: Selection): Selection => ({ ...selection, chosen: [], removed: [] });

export function toggleTeacher(selection: Selection, teacherId: string): Selection {
  const teacherIds = selection.teacherIds.includes(teacherId)
    ? selection.teacherIds.filter((id) => id !== teacherId)
    : [...selection.teacherIds, teacherId];
  return { ...selection, teacherIds };
}

/**
 * Corps du POST de lecture des cours. Un groupe qui n'est pas au référentiel de l'établissement
 * (groupe d'une classe connu par son seul nom) est envoyé par identifiant et par nom.
 */
export function coursesFilter(
  groupIds: string[],
  teacherIds: string[],
  groups: Group[],
  subGroups: SubGroups,
): CoursesFilter {
  const byId = new Map<string, { id: string; name: string; externalId?: string }>(groups.map((g) => [g.id, g]));
  for (const list of subGroups.values()) for (const g of list) if (!byId.has(g.id)) byId.set(g.id, g);
  const selected = groupIds.map((id) => byId.get(id)).filter((g): g is { id: string; name: string; externalId?: string } => !!g);
  return {
    teacherIds,
    groupIds: selected.map((g) => g.id),
    groupExternalIds: selected.map((g) => g.externalId).filter((x): x is string => !!x),
    groupNames: selected.map((g) => g.name),
    union: true,
    crossDateFilter: false,
  };
}
