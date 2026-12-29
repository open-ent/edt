import { afterEach, describe, expect, it, vi } from 'vitest';
import { PARENT_CHILD_STORAGE_KEY, pickChild, readCachedChild, readPreferredChild, rememberChild } from './parentChild';

const store = new Map<string, string>();
vi.stubGlobal('localStorage', {
  getItem: (k: string) => store.get(k) ?? null,
  setItem: (k: string, v: string) => void store.set(k, v),
});

describe('enfant partagé entre applications', () => {
  afterEach(() => {
    store.clear();
    vi.unstubAllGlobals();
    vi.stubGlobal('localStorage', {
      getItem: (k: string) => store.get(k) ?? null,
      setItem: (k: string, v: string) => void store.set(k, v),
    });
  });

  it('garde le choix partagé seulement s’il fait partie de la liste', () => {
    const children = [{ id: 'a' }, { id: 'b' }];
    expect(pickChild(children, 'b')).toBe('b');
    expect(pickChild(children, 'z')).toBe('a');
    expect(pickChild(children, null)).toBe('a');
    expect(pickChild([], 'b')).toBe('');
  });

  it('mémorise le choix localement et sur le compte', () => {
    const fetchMock = vi.fn().mockResolvedValue({ ok: true });
    vi.stubGlobal('fetch', fetchMock);
    rememberChild({ childId: 'b', structureId: 's2' });
    expect(store.get(PARENT_CHILD_STORAGE_KEY)).toBe('b');
    expect(readCachedChild()).toBe('b');
    const [url, init] = fetchMock.mock.calls[0];
    expect(url).toBe('/userbook/preference/parentChild');
    expect(init.method).toBe('PUT');
    expect(JSON.parse(init.body)).toEqual({ childId: 'b', structureId: 's2' });
  });

  it('lit la préférence du compte et ignore une valeur illisible', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue({ ok: true, json: async () => ({ preference: '{"childId":"b","structureId":"s2"}' }) }));
    expect(await readPreferredChild()).toEqual({ childId: 'b', structureId: 's2' });
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue({ ok: true, json: async () => ({ preference: 'pas du json' }) }));
    expect(await readPreferredChild()).toBeNull();
    vi.stubGlobal('fetch', vi.fn().mockRejectedValue(new Error('hors ligne')));
    expect(await readPreferredChild()).toBeNull();
  });
});
