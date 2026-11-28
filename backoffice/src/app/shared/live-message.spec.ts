import { ANNOUNCE_DELAY_MS, ListChangeAnnouncer, LiveMessage } from './live-message';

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
    expect(live.pending()).toBeNull();
    expect(vi.getTimerCount()).toBe(0);
  });
});

describe('Zone d’annonce : ListChangeAnnouncer', () => {
  interface Item {
    readonly id: string;
  }
  const A: Item = { id: 'a' };
  const B: Item = { id: 'b' };
  const C: Item = { id: 'c' };

  let live: LiveMessage<string>;
  let announcer: ListChangeAnnouncer<Item, string>;

  beforeEach(() => {
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] });
    live = new LiveMessage<string>();
    announcer = new ListChangeAnnouncer<Item, string>(live, ({ raised, closed }) =>
      [...closed.map((item) => `-${item.id}`), ...raised.map((item) => `+${item.id}`)].join(' '),
    );
  });

  afterEach(() => {
    vi.useRealTimers();
  });

  it('réunit les changements rapprochés en une annonce, sans doublon', () => {
    expect(announcer.announce([A], [A, B])).toBe(true);
    expect(announcer.announce([A, B], [B])).toBe(true);
    expect(announcer.announce([B], [B])).toBe(true);
    vi.advanceTimersByTime(ANNOUNCE_DELAY_MS);

    expect(live.current()).toBe('-a +b');
  });

  it('repart de la liste du moment une fois l’annonce écrite', () => {
    announcer.announce([A], [A, B]);
    vi.advanceTimersByTime(ANNOUNCE_DELAY_MS);
    announcer.announce([A, B], [A, B, C]);
    vi.advanceTimersByTime(ANNOUNCE_DELAY_MS);

    expect(live.current()).toBe('+c');
  });

  it('repart de la liste du moment quand un autre message a remplacé l’annonce', () => {
    announcer.announce([A], [A, B]);
    live.set('Résumé');
    announcer.announce([A, B], [A, B, C]);
    vi.advanceTimersByTime(ANNOUNCE_DELAY_MS);

    expect(live.current()).toBe('+c');
  });

  it('n’annonce rien quand les changements en attente se compensent', () => {
    announcer.announce([A], [A, B]);
    expect(announcer.announce([A, B], [A])).toBe(false);
    vi.advanceTimersByTime(ANNOUNCE_DELAY_MS);

    expect(live.current()).toBeNull();
    expect(live.pending()).toBeNull();
  });

  it('ne touche pas à un autre message en attente quand rien ne change', () => {
    live.set('Résumé');
    expect(announcer.announce([A], [A])).toBe(false);
    vi.advanceTimersByTime(ANNOUNCE_DELAY_MS);

    expect(live.current()).toBe('Résumé');
  });
});
