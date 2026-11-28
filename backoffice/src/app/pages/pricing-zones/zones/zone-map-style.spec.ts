import { zone } from '../../../../testing/zone-fixtures';
import {
  attributionHtml,
  BASEMAP_SOURCE,
  draftFeatures,
  DRAFT_SOURCE,
  MAP_COLORS,
  zoneFeatures,
  zoneMapStyle,
  ZONES_SOURCE,
} from './zone-map-style';

const ORIGIN = 'https://recette.fidju.sn';

describe('Style de la carte des zones', () => {
  it('lit le fond de carte sous /carte/ sur la même origine, sans service tiers ni sprite', () => {
    const style = zoneMapStyle(ORIGIN);

    expect(style.glyphs).toBe('https://recette.fidju.sn/carte/polices/{fontstack}/{range}.pbf');
    expect(style.sources[BASEMAP_SOURCE]).toEqual({
      type: 'vector',
      url: 'pmtiles://https://recette.fidju.sn/carte/ziguinchor.pmtiles',
    });
    expect(style.sprite).toBeUndefined();
    const urls = JSON.stringify(style).match(/https?:\/\/[^"\\]+/g) ?? [];
    expect(urls.every((url) => url.startsWith(ORIGIN))).toBe(true);
  });

  it('peint le fond aux couleurs de la charte et ajoute les zones au-dessus', () => {
    const style = zoneMapStyle(ORIGIN);
    const background = style.layers.find((layer) => layer.type === 'background');
    const ids = style.layers.map((layer) => layer.id);

    expect(JSON.stringify(background)).toContain(MAP_COLORS.background);
    expect(ids.slice(-6)).toEqual([
      'zones-fill',
      'zones-line-service',
      'zones-line-forbidden',
      'zones-label',
      'draft-fill',
      'draft-line',
    ]);
    expect(style.sources[ZONES_SOURCE]).toMatchObject({ type: 'geojson' });
    expect(style.sources[DRAFT_SOURCE]).toMatchObject({ type: 'geojson' });
  });

  it('sans nom de zone sur la carte quand l’écran le donne ailleurs (« Flotte en direct », #263)', () => {
    const ids = zoneMapStyle(ORIGIN, { zoneLabels: false }).layers.map((layer) => layer.id);

    expect(ids).not.toContain('zones-label');
    expect(ids.slice(-5)).toEqual([
      'zones-fill',
      'zones-line-service',
      'zones-line-forbidden',
      'draft-fill',
      'draft-line',
    ]);
    expect(zoneMapStyle(ORIGIN, { zoneLabels: true }).layers.map((layer) => layer.id)).toContain(
      'zones-label',
    );
  });

  it('écrit l’attribution OpenStreetMap avec un lien, texte échappé', () => {
    expect(attributionHtml("© les contributeurs d'OpenStreetMap")).toBe(
      '<a href="https://www.openstreetmap.org/copyright" target="_blank" rel="noopener noreferrer">' +
        "© les contributeurs d'OpenStreetMap</a>",
    );
    expect(attributionHtml('<b>&')).toContain('&lt;b&gt;&amp;');
  });

  it('transforme les zones en entités, la zone choisie marquée', () => {
    const features = zoneFeatures([zone({ id: 'a' }), zone({ id: 'b', type: 'FORBIDDEN' })], 'b');

    expect(features.features.map((feature) => feature.properties)).toEqual([
      { id: 'a', name: 'Zone de démonstration', type: 'SERVICE', selected: false },
      { id: 'b', name: 'Zone de démonstration', type: 'FORBIDDEN', selected: true },
    ]);
    expect(features.features[0].geometry).toEqual({
      type: 'Polygon',
      coordinates: zone().geometry.coordinates,
    });
  });

  it('dessine le tracé en ligne à 2 sommets, en polygone fermé dès 3', () => {
    expect(draftFeatures(null).features).toEqual([]);
    expect(draftFeatures({ vertices: [[0, 0]], selected: null, holes: [] }).features).toEqual([]);
    expect(
      draftFeatures({
        vertices: [
          [0, 0],
          [1, 0],
        ],
        selected: null,
        holes: [],
      }).features[0].geometry.type,
    ).toBe('LineString');
    expect(
      draftFeatures({
        vertices: [
          [0, 0],
          [1, 0],
          [1, 1],
        ],
        selected: 0,
        holes: [],
      }).features[0].geometry,
    ).toEqual({
      type: 'Polygon',
      coordinates: [
        [
          [0, 0],
          [1, 0],
          [1, 1],
          [0, 0],
        ],
      ],
    });
  });
});
