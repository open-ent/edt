import { describe, expect, it } from 'vitest';

import { icalUrl } from './api';

describe('icalUrl', () => {
  it('construit l\'adresse de son propre emploi du temps', () => {
    expect(icalUrl('s1', '2025-09-01', '2025-09-07')).toBe('/edt/ical?structureId=s1&start=2025-09-01&end=2025-09-07');
  });

  it('ajoute l\'enfant pour un parent', () => {
    expect(icalUrl('s1', '2025-09-01', '2025-09-07', 'e1')).toBe(
      '/edt/ical?structureId=s1&start=2025-09-01&end=2025-09-07&studentId=e1',
    );
  });

  it('encode les caractères spéciaux d\'identifiant', () => {
    expect(icalUrl('a b&c', '2025-09-01', '2025-09-07')).toContain('structureId=a+b%26c');
  });
});
