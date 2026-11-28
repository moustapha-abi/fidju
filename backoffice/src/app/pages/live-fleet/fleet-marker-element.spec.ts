import { AlertMapMarker, FleetMapMarker } from './fleet-map-adapter';
import { fillAlertMarker, fillFleetMarker } from './fleet-marker-element';

const NUMBERED: FleetMapMarker = {
  id: 'v-1',
  position: [-16.2733, 12.5681],
  fleetNumber: '01',
  plateNumber: 'DEMO-ZG-01',
  state: 'ON_RIDE',
  stateText: 'En course',
  silentText: null,
  dimmed: false,
  title: 'DEMO-ZG-01 · En course · position de 10:41:57',
};

describe('Contenu du repère de tricycle (Flotte en direct)', () => {
  let element: HTMLElement;

  beforeEach(() => {
    element = document.createElement('div');
    element.className = 'maplibregl-marker';
  });

  function text(selector: string): string | null {
    return element.querySelector(selector)?.textContent?.trim() ?? null;
  }

  it('écrit le numéro du tricycle dans le disque et l’état dans l’étiquette', () => {
    fillFleetMarker(element, NUMBERED, false);

    expect(text('.fj-fleet-disc')).toBe('01');
    expect(element.querySelector('.fj-fleet-disc .fj-fleet-dot')).not.toBeNull();
    expect(text('.fj-fleet-chip .fj-fleet-state')).toBe('En course');
    // Le numéro suffit : pas d'immatriculation dans l'étiquette.
    expect(element.querySelector('.fj-fleet-plate')).toBeNull();
    expect(element.title).toBe('DEMO-ZG-01 · En course · position de 10:41:57');
    expect(element.classList).toContain('maplibregl-marker');
    expect(element.classList).toContain('fj-fleet-marker-ON_RIDE');
  });

  it('sans numéro de flotte, laisse le disque vide et met l’immatriculation dans l’étiquette', () => {
    fillFleetMarker(
      element,
      {
        ...NUMBERED,
        fleetNumber: null,
        state: 'AVAILABLE',
        stateText: 'Disponible',
        silentText: 'Tablette silencieuse',
        dimmed: true,
      },
      false,
    );

    const disc = element.querySelector('.fj-fleet-disc') as HTMLElement;
    // Disque de 36 px : seule la pastille d'état, aucun texte, pas d'immatriculation.
    expect(disc.textContent).toBe('');
    expect(disc.children.length).toBe(1);
    expect(disc.querySelector('.fj-fleet-dot')).not.toBeNull();

    const lines = Array.from(element.querySelectorAll('.fj-fleet-chip > span')).map((line) => [
      line.className,
      line.textContent,
    ]);
    expect(lines).toEqual([
      ['fj-fleet-plate', 'DEMO-ZG-01'],
      ['fj-fleet-state', 'Disponible'],
      ['fj-fleet-silent', 'Tablette silencieuse'],
    ]);
    // Infobulle inchangée.
    expect(element.title).toBe('DEMO-ZG-01 · En course · position de 10:41:57');
  });

  it('remplace le contenu et les classes d’état à chaque mise à jour', () => {
    fillFleetMarker(element, { ...NUMBERED, fleetNumber: null }, true);
    expect(element.classList).toContain('fj-fleet-marker-selected');

    fillFleetMarker(element, { ...NUMBERED, state: 'OFF_DUTY', dimmed: true }, false);

    expect(text('.fj-fleet-disc')).toBe('01');
    expect(element.querySelector('.fj-fleet-plate')).toBeNull();
    expect(element.querySelectorAll('.fj-fleet-disc').length).toBe(1);
    expect(element.classList).not.toContain('fj-fleet-marker-ON_RIDE');
    expect(element.classList).not.toContain('fj-fleet-marker-selected');
    expect(element.classList).toContain('fj-fleet-marker-OFF_DUTY');
    expect(element.classList).toContain('fj-fleet-marker-dimmed');
    expect(element.classList).toContain('maplibregl-marker');
  });
});

describe('Dernière position connue d’une tablette silencieuse (Flotte en direct)', () => {
  const ALERT: AlertMapMarker = {
    id: 'a-1',
    position: [-16.2801, 12.5598],
    label: 'Dernière position connue',
    title: 'DEMO-ZG-02 · tablette silencieuse · dernière position connue à 10:36:40',
  };

  it('écrit l’étiquette en texte brut, garde les classes de MapLibre et suit la sélection', () => {
    const element = document.createElement('div');
    element.className = 'maplibregl-marker';

    fillAlertMarker(element, { ...ALERT, label: '<b>x</b>' }, true);
    expect(element.querySelector('b')).toBeNull();
    expect(element.querySelector('.fj-alert-label')?.textContent).toBe('<b>x</b>');
    expect(element.classList).toContain('fj-alert-marker-selected');

    fillAlertMarker(element, ALERT, false);
    expect(element.querySelectorAll('.fj-alert-label')).toHaveLength(1);
    expect(element.querySelector('.fj-alert-dot')).not.toBeNull();
    expect(element.querySelector('.fj-alert-label')?.textContent).toBe('Dernière position connue');
    expect(element.title).toBe(ALERT.title);
    expect(element.classList).toContain('fj-alert-marker');
    expect(element.classList).toContain('maplibregl-marker');
    expect(element.classList).not.toContain('fj-alert-marker-selected');
  });

  it('marque en rouge la position d’une alerte de sécurité, et retire la marque si le type change', () => {
    const element = document.createElement('div');

    fillAlertMarker(element, { ...ALERT, kind: 'safety', label: 'Alerte de sécurité' }, false);
    expect(element.classList).toContain('fj-alert-marker-safety');
    expect(element.querySelector('.fj-alert-label')?.textContent).toBe('Alerte de sécurité');

    fillAlertMarker(element, ALERT, false);
    expect(element.classList).not.toContain('fj-alert-marker-safety');
  });
});
