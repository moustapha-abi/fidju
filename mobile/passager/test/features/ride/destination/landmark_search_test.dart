import 'package:flutter_test/flutter_test.dart';
import 'package:passager/features/ride/destination/landmark.dart';
import 'package:passager/features/ride/destination/landmark_search.dart';

import 'support.dart';

List<String> names(List<Landmark> list) => list.map((Landmark l) => l.name).toList();

void main() {
  group('normalisation', () {
    test('sans accent ni majuscule, ë ñ é à ó tolérés', () {
      expect(normalizeForSearch('Hôpital Régional'), 'hopital regional');
      expect(normalizeForSearch('Bëño Ñandé Àgóra'), 'beno nande agora');
      expect(normalizeForSearch('ÉGLISE'), 'eglise');
    });

    test('traits d\'union, apostrophes et espaces multiples réunis', () {
      expect(normalizeForSearch('Saint-Maur'), 'saint maur');
      expect(normalizeForSearch('  Marché   de  l’Escale '), 'marche de l escale');
      expect(normalizeForSearch('Gare routière'), 'gare routiere');
    });
  });

  group('tri alphabétique', () {
    test('sans tenir compte des accents ni des majuscules', () {
      final List<Landmark> sorted = sortedAlphabetically(<Landmark>[
        landmark('Zone franche'),
        landmark('église'),
        landmark('Hôpital'),
        landmark('Aéroport'),
        landmark('Eau'),
      ]);
      expect(names(sorted), <String>['Aéroport', 'Eau', 'église', 'Hôpital', 'Zone franche']);
    });

    test('ne modifie pas la liste d\'origine', () {
      final List<Landmark> original = List<Landmark>.of(sampleLandmarks);
      sortedAlphabetically(original);
      expect(names(original), names(sampleLandmarks));
    });
  });

  group('recherche', () {
    test('champ vide ou espaces : tous les repères par ordre alphabétique', () {
      final List<String> expected = names(sortedAlphabetically(sampleLandmarks));
      expect(names(searchLandmarks(sampleLandmarks, '')), expected);
      expect(names(searchLandmarks(sampleLandmarks, '   ')), expected);
      expect(expected.length, sampleLandmarks.length);
      expect(expected.first, 'Église de Santhiaba');
    });

    test('une seule lettre : pas de filtre', () {
      expect(searchLandmarks(sampleLandmarks, 'h'), hasLength(sampleLandmarks.length));
    });

    test('à partir de 2 lettres : seuls les repères qui correspondent', () {
      expect(names(searchLandmarks(sampleLandmarks, 'mar')), <String>[
        'Marché de Boucotte',
        'Marché Saint-Maur',
      ]);
      expect(names(searchLandmarks(sampleLandmarks, 'mai')), <String>['Maison des jeunes']);
      expect(minSearchLength, 2);
    });

    test('sans accent ni majuscule : « HOPITAL » et « eglise » trouvent leurs repères', () {
      expect(names(searchLandmarks(sampleLandmarks, 'HOPITAL')), <String>['Hôpital régional']);
      expect(names(searchLandmarks(sampleLandmarks, 'eglise')), <String>['Église de Santhiaba']);
      expect(names(searchLandmarks(sampleLandmarks, 'santhiaba')), <String>['Église de Santhiaba']);
    });

    test('recherche aussi sur le quartier', () {
      expect(names(searchLandmarks(sampleLandmarks, 'escale')), <String>[
        'Gare routière',
        'Port de Ziguinchor',
      ]);
      expect(names(searchLandmarks(sampleLandmarks, 'nema')), <String>['Hôpital régional']);
    });

    test('les noms qui commencent par la saisie passent d\'abord', () {
      final List<Landmark> list = <Landmark>[
        landmark('Boulevard', neighborhood: 'Marché'),
        landmark('Carré Marché'),
        landmark('Marché central'),
        landmark('Marina'),
      ];
      expect(names(searchLandmarks(list, 'mar')), <String>[
        'Marché central',
        'Marina',
        'Boulevard',
        'Carré Marché',
      ]);
    });

    test('aucune correspondance : liste vide, jamais un lieu hors liste', () {
      expect(searchLandmarks(sampleLandmarks, 'zzz'), isEmpty);
      expect(searchLandmarks(sampleLandmarks, 'rue de la paix 12'), isEmpty);
    });
  });
}
