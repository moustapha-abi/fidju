import { safetyMapHeight } from './safety-map-height';

describe('hauteur de la carte pendant une alerte de sécurité', () => {
  it('prend ce qui reste de la fenêtre sous le haut de la carte', () => {
    expect(safetyMapHeight(800, 407, 0)).toBe(381);
  });

  it('ne descend pas sous 240 px ni ne dépasse 720 px', () => {
    expect(safetyMapHeight(800, 900, 0)).toBe(240);
    expect(safetyMapHeight(1600, 300, 0)).toBe(720);
  });

  it('ne change pas quand une alerte est dépliée', () => {
    expect(safetyMapHeight(800, 407 + 90, 90)).toBe(safetyMapHeight(800, 407, 0));
  });
});
