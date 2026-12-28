import { useTranslation } from 'react-i18next';

import type { Group, Teacher } from '../api';
import { groupColor, textOn } from '../colors';
import { deselectAll, effectiveGroupIds, nestGroups, selectAll, Selection, SubGroups, toggleGroup, toggleTeacher } from '../filter';

interface Props {
  groups: Group[];
  /** Groupes des classes choisies seulement (règle de sélection). */
  subGroups: SubGroups;
  /** Groupes de TOUTES les classes, pour les ranger sous leur classe dans la liste. */
  links: SubGroups;
  teachers: Teacher[];
  selection: Selection;
  onChange: (selection: Selection) => void;
}


/**
 * Bouton « × » de retrait, stylé explicitement : la classe btn-link est invisible avec le thème des
 * modules React (texte de la couleur du fond), la croix n'apparaissait pas.
 */
const REMOVE_BUTTON = { color: '#555', fontSize: 16, fontWeight: 700, lineHeight: 1, cursor: 'pointer' };

/**
 * Titre de section dans la police du texte courant : la police de titre du thème (h2) est trop
 * fine à cette taille, ex. « CLASSES / GROUPES » peu lisible avec le thème 1d.
 */
const SECTION_TITLE = { fontSize: 15, fontWeight: 700, textTransform: 'uppercase' as const, letterSpacing: '0.03em' };

/** Teinte des groupes ajoutés par leur classe sans couleur propre au référentiel. */
const SUBGROUP_COLOR = 'rgba(22, 46, 174, 0.7)';

/** Groupe rangé sous sa classe : décalé et relié à elle par un filet. */
const NESTED = { width: 'calc(100% - 16px)', marginLeft: 16, fontWeight: 500 };

/** Sous-titre des groupes communs à plusieurs classes ou sans classe. */
const SUBSECTION_TITLE = { fontSize: 13, fontWeight: 700, color: '#555' };

const pill = (active: boolean, color: string) => ({
  display: 'block',
  width: '100%',
  textAlign: 'left' as const,
  border: 0,
  borderRadius: 12,
  padding: '2px 10px',
  marginBottom: 4,
  fontSize: 13,
  fontWeight: 600,
  color: active ? textOn(color) : '#fff',
  background: active ? color : 'rgba(160, 167, 179, 1)',
  cursor: 'pointer',
});

/**
 * Barre latérale du personnel et des enseignants : enseignants retenus, classes et groupes à
 * afficher (même présentation que l'IHM AngularJS : pastille colorée = affiché, grise = masqué).
 * Ex. clic sur « 401 » → 401 et ses groupes s'affichent ; clic sur « 401 grp B » → ce seul groupe
 * est retiré.
 */
export function FilterSidebar({ groups, subGroups, links, teachers, selection, onChange }: Props) {
  const { t } = useTranslation(['edt', 'common']);
  const shown = new Set(effectiveGroupIds(selection, subGroups));
  const teacherName = (id: string) => teachers.find((x) => x.id === id)?.displayName ?? id;

  // Groupes rangés sous leur classe ; ceux de plusieurs classes ou sans classe, en fin de liste.
  const nested = nestGroups(groups, links.size > 0 ? links : subGroups);

  const groupPill = (g: Group, nestedUnderClass: boolean) => (
    <button
      key={g.id}
      type="button"
      aria-pressed={shown.has(g.id)}
      data-nested={nestedUnderClass ? 'true' : undefined}
      style={{ ...pill(shown.has(g.id), g.color === undefined ? SUBGROUP_COLOR : groupColor(g.color)), ...(nestedUnderClass ? NESTED : {}) }}
      onClick={() => onChange(toggleGroup(selection, g.id, subGroups))}
    >
      {shown.has(g.id) && <span aria-hidden>✓ </span>}
      {g.isInCurrentTeacher ? `${g.name} ${t('edt.timetable.group.mine')}` : g.name}
    </button>
  );

  return (
    <aside className="card p-12" aria-label={t('edt.timetable.filter.title')} style={{ minWidth: 220 }}>
      {selection.teacherIds.length > 0 && (
        <section className="mb-16">
          <div role="heading" aria-level={2} style={SECTION_TITLE} className="mb-8">{t('edt.timetable.filter.teachers')}</div>
          <ul className="list-unstyled m-0">
            {selection.teacherIds.map((id) => (
              <li key={id} className="d-flex align-items-center justify-content-between mb-4">
                <span style={{ fontSize: 15 }}>{teacherName(id)}</span>
                <button
                  type="button"
                  className="border-0 bg-transparent p-0"
                  style={REMOVE_BUTTON}
                  aria-label={t('edt.timetable.filter.remove', { 0: teacherName(id) })}
                  onClick={() => onChange(toggleTeacher(selection, id))}
                >
                  ×
                </button>
              </li>
            ))}
          </ul>
        </section>
      )}

      <section>
        <div role="heading" aria-level={2} style={SECTION_TITLE} className="mb-8">{t('edt.timetable.filter.title')}</div>
        <div className="d-flex gap-8 mb-8 flex-wrap">
          <button
            type="button"
            className="btn btn-sm btn-primary"
            disabled={groups.every((g) => shown.has(g.id))}
            onClick={() => onChange(selectAll(selection, groups))}
          >
            {t('edt.utils.select.all')}
          </button>
          <button
            type="button"
            className="btn btn-sm btn-secondary"
            disabled={shown.size === 0}
            onClick={() => onChange(deselectAll(selection))}
          >
            {t('edt.utils.deselect.all')}
          </button>
        </div>
        {nested.classes.map(({ cls, children }) => (
          <div key={cls.id} data-class-block={cls.id}>
            {groupPill(cls, false)}
            {children.map((g) => groupPill(g, true))}
          </div>
        ))}
        {nested.shared.length > 0 && (
          <div className="mt-8">
            <div role="heading" aria-level={3} style={SUBSECTION_TITLE} className="mb-4">{t('edt.timetable.filter.shared')}</div>
            {nested.shared.map((g) => groupPill(g, false))}
          </div>
        )}
        {nested.others.length > 0 && (
          <div className="mt-8">
            <div role="heading" aria-level={3} style={SUBSECTION_TITLE} className="mb-4">{t('edt.timetable.filter.others')}</div>
            {nested.others.map((g) => groupPill(g, false))}
          </div>
        )}
      </section>

    </aside>
  );
}

export default FilterSidebar;
