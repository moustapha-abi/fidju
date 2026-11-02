import { ANNOUNCE_DELAY_MS, LiveMessage } from './live-message';

describe('Zone d’annonce : LiveMessage', () => {
  beforeEach(() => {
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] });
  });

  afterEach(() => {
    vi.useRealTimers();
  });

  it('vide la zone, puis écrit le message après le délai', () => {
    const live = new LiveMessage<string>();
    live.set('Liste relue');

    expect(live.current()).toBeNull();
    vi.advanceTimersByTime(ANNOUNCE_DELAY_MS - 1);
    expect(live.current()).toBeNull();
    vi.advanceTimersByTime(1);
    expect(live.current()).toBe('Liste relue');
  });

  it('vide la zone avant de réécrire un message identique', () => {
    const live = new LiveMessage<string>();
    live.set('Liste relue');
    vi.advanceTimersByTime(ANNOUNCE_DELAY_MS);

    live.set('Liste relue');
    expect(live.current()).toBeNull();
    vi.advanceTimersByTime(ANNOUNCE_DELAY_MS);
    expect(live.current()).toBe('Liste relue');
  });

  it('remplace un message en attente, et reste vide pour null', () => {
    const live = new LiveMessage<string>();
    live.set('Chargement');
    live.set('Résumé');
    vi.advanceTimersByTime(ANNOUNCE_DELAY_MS);
    expect(live.current()).toBe('Résumé');

    live.set(null);
    vi.advanceTimersByTime(ANNOUNCE_DELAY_MS);
    expect(live.current()).toBeNull();
  });

  it('abandonne le message en attente', () => {
    const live = new LiveMessage<string>();
    live.set('Liste relue');
    live.cancel();
    vi.advanceTimersByTime(ANNOUNCE_DELAY_MS);

    expect(live.current()).toBeNull();
    expect(vi.getTimerCount()).toBe(0);
  });
});
