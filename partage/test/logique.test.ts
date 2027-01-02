import { describe, expect, it, vi } from 'vitest';
import { repondre, REPONSES } from '../bouchon/reponses.js';
import { lireTrajet } from '../src/api.js';
import { lireCourse, STATUTS } from '../src/course.js';
import { ecranSuivant, Ecran } from '../src/ecran.js';
import { heureDakar } from '../src/heure.js';
import { JETON_MAX, JETON_MIN, lireJeton } from '../src/jeton.js';

describe('lecture du jeton après « # »', () => {
  it('accepte tous les jetons du bouchon', () => {
    for (const jeton of Object.keys(REPONSES)) expect(lireJeton(`#${jeton}`)).toBe(jeton);
  });

  it('lit le jeton du fragment', () => {
    expect(lireJeton('#bouchon-acceptee')).toBe('bouchon-acceptee');
  });

  it('refuse une adresse sans jeton, coupée ou trop longue', () => {
    for (const fragment of ['', '#', '#abc', `#${'a'.repeat(JETON_MIN - 1)}`]) {
      expect(lireJeton(fragment)).toBeNull();
    }
    expect(lireJeton(`#${'a'.repeat(JETON_MAX + 1)}`)).toBeNull();
    expect(lireJeton(`#${'a'.repeat(JETON_MAX)}`)).not.toBeNull();
  });
});

describe('heure en Africa/Dakar', () => {
  it('affiche l’heure de Dakar, quel que soit le fuseau du téléphone', () => {
    expect(heureDakar(new Date('2027-01-02T10:31:59Z'))).toBe('10:31');
    expect(heureDakar(new Date('2027-07-02T00:05:00+02:00'))).toBe('22:05');
    expect(heureDakar(new Date('2027-01-02T00:00:00Z'))).toBe('00:00');
  });
});

describe('lecture de SharedRideView', () => {
  it('choisit l’état de chaque statut du contrat', () => {
    expect(STATUTS.map((status) => lireCourse({ status })?.phase)).toEqual([
      'recherche',
      'recherche',
      'recherche',
      'acceptee',
      'surplace',
      'encourse',
      'terminee',
      'terminee',
      'annulee',
    ]);
  });

  it('ne reprend que les champs montrés', () => {
    const course = lireCourse({
      ...(repondre('bouchon-acceptee').corps as object),
      passengerName: 'Awa',
      phone: '+221770000000',
      pickup: { label: 'Marché' },
      dropoff: { label: 'Gare' },
      priceXof: 500,
      etaSeconds: 120,
    });
    expect(course).toEqual({
      phase: 'acceptee',
      prenom: 'Modou',
      tricycle: { numero: '02', plaque: 'DEMO-ZG-02' },
      position: { lat: 12.5681, lng: -16.2719 },
      releveA: new Date('2027-01-02T10:25:00Z'),
    });
  });

  it.each([
    ['absente', null, '2027-01-02T10:25:00Z'],
    ['sans coordonnées', {}, '2027-01-02T10:25:00Z'],
    ['en texte', { lat: '12.5', lng: '-16.2' }, '2027-01-02T10:25:00Z'],
    ['hors bornes', { lat: 91, lng: -16.2 }, '2027-01-02T10:25:00Z'],
    ['sans heure', { lat: 12.5, lng: -16.2 }, null],
    ['à l’heure illisible', { lat: 12.5, lng: -16.2 }, 'hier'],
  ])('ne retient pas une position %s', (_, lastPosition, lastPositionAt) => {
    const course = lireCourse({ status: 'ACCEPTEE', lastPosition, lastPositionAt });
    expect(course).toMatchObject({ position: null, releveA: null });
  });

  it('ne garde ni chauffeur ni position après la fin de la course', () => {
    const corps = { ...(repondre('bouchon-acceptee').corps as object), status: 'PAYEE' };
    expect(lireCourse(corps)).toEqual({
      phase: 'terminee',
      prenom: null,
      tricycle: null,
      position: null,
      releveA: null,
    });
  });

  it('refuse une réponse qui n’est pas une vue partagée', () => {
    for (const corps of [null, 'x', {}, { status: 'INCONNU' }]) expect(lireCourse(corps)).toBeNull();
  });
});

function appelQui(status: number, corps: unknown) {
  return vi.fn<typeof fetch>(async () => new Response(JSON.stringify(corps), { status }));
}

describe('appel de getSharedRide', () => {
  it('appelle la même origine, sans cookie, Referer ni cache', async () => {
    const appel = appelQui(200, repondre('bouchon-acceptee').corps);
    await lireTrajet('jeton/à?part#', appel);
    const [adresse, options] = appel.mock.calls[0] ?? [];
    expect(adresse).toBe('/api/v1/shared-rides/jeton%2F%C3%A0%3Fpart%23');
    expect(options).toMatchObject({
      credentials: 'omit',
      cache: 'no-store',
      referrerPolicy: 'no-referrer',
      redirect: 'error',
    });
  });

  it.each([
    [200, repondre('bouchon-en-course').corps, 'course'],
    [200, { status: 'INCONNU' }, 'erreur'],
    [400, {}, 'indisponible'],
    [404, repondre('inconnu-0000000000').corps, 'indisponible'],
    [404, { code: 'RESOURCE_NOT_FOUND' }, 'erreur'],
    [429, {}, 'erreur'],
    [500, {}, 'erreur'],
  ])('traduit la réponse %i', async (status, corps, type) => {
    expect((await lireTrajet('bouchon-acceptee', appelQui(status, corps))).type).toBe(type);
  });

  it('rend une erreur sans réseau', async () => {
    const appel = vi.fn<typeof fetch>(async () => {
      throw new TypeError('réseau');
    });
    expect(await lireTrajet('bouchon-acceptee', appel)).toEqual({ type: 'erreur' });
  });
});

describe('écran suivant', () => {
  const course = lireCourse(repondre('bouchon-acceptee').corps);
  if (!course) throw new Error('bouchon illisible');
  const affiche: Ecran = {
    type: 'course',
    course,
    lueA: new Date(0),
    enCours: true,
    enEchec: false,
  };

  it('garde les dernières informations après un échec', () => {
    expect(ecranSuivant(affiche, { type: 'erreur' }, new Date())).toEqual({
      ...affiche,
      enCours: false,
      enEchec: true,
    });
  });

  it('les efface quand le lien est arrêté', () => {
    expect(ecranSuivant(affiche, { type: 'indisponible' }, new Date())).toEqual({
      type: 'indisponible',
    });
  });

  it('montre l’échec quand rien n’a encore été lu', () => {
    expect(ecranSuivant({ type: 'chargement' }, { type: 'erreur' }, new Date())).toEqual({
      type: 'echec',
    });
  });
});
