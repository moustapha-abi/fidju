import { LANDMARKS } from '../../../../testing/ride-fixtures';
import { filterLandmarks, normalizeSearch } from './landmark-search';

function names(query: string): string[] {
  return filterLandmarks(LANDMARKS, query).map((landmark) => landmark.name);
}

describe('Recherche des repères', () => {
  it('ramène casse, accents, apostrophes et espaces à une forme comparable', () => {
    expect(normalizeSearch('  ÉGLISE  Saint-Antoine ')).toBe('eglise saint antoine');
    expect(normalizeSearch('Marché de l’Escale')).toBe('marche de l escale');
    expect(normalizeSearch("Marché de l'Escale")).toBe('marche de l escale');
    expect(normalizeSearch('Sitoé')).toBe('sitoe');
  });

  it('propose toute la liste, dans l’ordre du serveur, quand la recherche est vide', () => {
    expect(names('')).toEqual(LANDMARKS.map((landmark) => landmark.name));
    expect(names('   ')).toHaveLength(LANDMARKS.length);
  });

  it('trouve un repère par une partie de son nom, sans tenir compte des accents', () => {
    expect(names('marche')).toEqual(['Marché Saint-Maur']);
    expect(names('AEROPORT')).toEqual(['Aéroport de Ziguinchor']);
    expect(names('sitoe')).toEqual(['Rond-point Aline Sitoé Diatta']);
  });

  it('trouve un repère par son quartier', () => {
    expect(names('goumel')).toEqual(['Gare routière de Ziguinchor']);
    expect(names('Boucotte')).toEqual(['Marché Saint-Maur']);
  });

  it('demande que chaque mot se trouve dans le nom ou le quartier', () => {
    expect(names('ziguinchor')).toEqual(['Aéroport de Ziguinchor', 'Gare routière de Ziguinchor']);
    expect(names('gare goumel')).toEqual(['Gare routière de Ziguinchor']);
    expect(names('gare kansahoudi')).toEqual([]);
  });

  it('ne trouve rien pour un texte absent', () => {
    expect(names('stade')).toEqual([]);
  });
});
