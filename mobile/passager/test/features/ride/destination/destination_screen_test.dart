import 'dart:async';
import 'dart:io';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/app.dart';
import 'package:passager/app_router.dart';
import 'package:passager/features/ride/destination/destination_providers.dart';
import 'package:passager/features/ride/destination/destination_screen.dart';
import 'package:passager/features/ride/destination/landmark.dart';
import 'package:passager/features/ride/destination/landmark_search.dart';
import 'package:passager/features/ride/destination/landmark_store.dart';
import 'package:passager/l10n/generated/app_localizations.dart';

import '../../../support/auth_fakes.dart';
import 'support.dart';

final AppLocalizations fr = lookupAppLocalizations(const Locale('fr'));

MemoryStore staleCopy() => MemoryStore(
  StoredLandmarks(fetchedAt: fixedNow.subtract(const Duration(days: 2)), items: sampleLandmarks),
);

Finder tile(String id) => find.byKey(ValueKey<String>(id));

/// Zones tactiles des lignes de repères seulement : la carte et le départ ont leurs propres boutons.
Finder rows() => find.descendant(
  of: find.byWidgetPredicate((Widget w) => w.runtimeType.toString() == '_LandmarkTile'),
  matching: find.byType(InkWell),
);

/// Boutons de la liste (hors carte).
Finder listButtons(Type type) =>
    find.descendant(of: find.byKey(const ValueKey<String>('destination-list')), matching: find.byType(type));

Future<void> type(WidgetTester tester, String text) async {
  await tester.enterText(find.byType(TextField), text);
  await tester.pump();
}

void main() {
  group('liste et recherche', () {
    testWidgets('champ vide : tous les repères par ordre alphabétique', (WidgetTester tester) async {
      await pumpDestination(
        tester,
        overrides: overridesFor(clientReturning(sampleLandmarks)),
        height: 2400,
      );

      expect(find.text(fr.destinationTitle), findsOneWidget);
      expect(fr.destinationTitle, 'Où allez-vous ?');
      expect(find.text(fr.destinationFieldLabel), findsOneWidget);
      expect(fr.destinationFieldLabel, 'Quartier ou repère');
      expect(find.text(fr.destinationFieldHint), findsOneWidget);
      expect(fr.destinationFieldHint, 'Marché, gare, hôpital…');
      final List<String> expected = sortedAlphabetically(sampleLandmarks)
          .map((Landmark l) => l.id)
          .toList();
      final List<double> tops = <double>[
        for (final String id in expected) tester.getTopLeft(tile(id)).dy,
      ];
      expect(tops, orderedEquals(<double>[...tops]..sort()));
      expect(tops.toSet(), hasLength(sampleLandmarks.length));
      expect(find.byIcon(Icons.place_outlined), findsNWidgets(sampleLandmarks.length));
      expect(find.text(fr.destinationNoMatch), findsNothing);
      expect(find.text(fr.destinationOfflineBanner), findsNothing);
    });

    testWidgets('saisie de 2 lettres : seuls les repères de la liste, noms en premier', (
      WidgetTester tester,
    ) async {
      await pumpDestination(
        tester,
        overrides: overridesFor(clientReturning(sampleLandmarks)),
        height: 2400,
      );

      await type(tester, 'MA');
      expect(tile('maison'), findsOneWidget);
      expect(tile('marche-boucotte'), findsOneWidget);
      expect(tile('marche-saint-maur'), findsOneWidget);
      // « Néma » (quartier) contient « ma » : présent, mais après les noms qui commencent par « ma ».
      expect(tile('hopital'), findsOneWidget);
      expect(tester.getTopLeft(tile('marche-saint-maur')).dy,
          lessThan(tester.getTopLeft(tile('hopital')).dy));
      expect(tile('gare'), findsNothing);
      expect(tile('port'), findsNothing);

      await type(tester, 'hopital');
      expect(tile('hopital'), findsOneWidget);
      expect(rows(), findsOneWidget);

      await type(tester, 'escale');
      expect(tile('gare'), findsOneWidget);
      expect(tile('port'), findsOneWidget);
    });

    testWidgets('une lettre : la liste complète reste affichée', (WidgetTester tester) async {
      await pumpDestination(
        tester,
        overrides: overridesFor(clientReturning(sampleLandmarks)),
        height: 2400,
      );
      await type(tester, 'z');
      expect(rows(), findsNWidgets(sampleLandmarks.length));
    });

    testWidgets('aucune correspondance : message, aucun bouton mort', (WidgetTester tester) async {
      await pumpDestination(tester, overrides: overridesFor(clientReturning(sampleLandmarks)));

      await type(tester, 'xyz');

      expect(find.text(fr.destinationNoMatch), findsOneWidget);
      expect(fr.destinationNoMatch, 'Aucun repère ne correspond.');
      expect(find.text(fr.destinationNoMatchHint), findsOneWidget);
      expect(fr.destinationNoMatchHint, 'Essayez un autre quartier ou effacez votre recherche.');
      expect(rows(), findsNothing);
      expect(listButtons(FidjuButton), findsNothing);
      expect(listButtons(ElevatedButton), findsNothing);
    });

    testWidgets('searchPlaces n\'est jamais appelée : tout appel autre que listLandmarks échoue', (
      WidgetTester tester,
    ) async {
      final FakeApiClient client = clientReturning(sampleLandmarks);
      await pumpDestination(tester, overrides: overridesFor(client));

      for (final String query in <String>['ma', 'xyz', 'rue 12 de la paix', 'ho', '']) {
        await type(tester, query);
      }
      await tester.tap(rows().first);
      await tester.pump();

      expect(tester.takeException(), isNull);
      expect(
        client.calls.map((RecordedCall c) => c.path).toSet(),
        <String>{ApiOperation.listLandmarks.path},
      );
      expect(client.calls, hasLength(1), reason: 'la recherche est locale, aucune requête par saisie');
      expect(ApiOperation.declared.map((ApiOperation o) => o.operationId),
          isNot(contains('searchPlaces')));
    });

    test('le code de l\'app passager ne référence pas searchPlaces', () {
      for (final FileSystemEntity entity in Directory('lib').listSync(recursive: true)) {
        if (entity is! File || !entity.path.endsWith('.dart')) continue;
        final String source = entity.readAsStringSync();
        expect(source.contains('searchPlaces'), isFalse, reason: entity.path);
        expect(source.contains('places/search'), isFalse, reason: entity.path);
      }
    });
  });

  group('choix du repère', () {
    testWidgets('le choix publie id, nom et point, et marque la ligne', (WidgetTester tester) async {
      final ProviderContainer container = await pumpDestination(
        tester,
        overrides: overridesFor(clientReturning(sampleLandmarks)),
        height: 2400,
      );
      expect(container.read(destinationSelectionProvider), isNull);

      await tester.tap(tile('gare'));
      await tester.pump();

      final Landmark gare = sampleLandmarks.firstWhere((Landmark l) => l.id == 'gare');
      expect(
        container.read(destinationSelectionProvider),
        DestinationSelection(id: 'gare', name: 'Gare routière', point: gare.point),
      );
      expect(find.byIcon(Icons.check_circle), findsOneWidget);
    });
  });

  group('réseau', () {
    testWidgets('chargement de la première récupération', (WidgetTester tester) async {
      final Completer<ApiResponse> pending = Completer<ApiResponse>();
      final FakeApiClient client = FakeApiClient((RecordedCall call) => pending.future);
      await pumpDestination(tester, overrides: overridesFor(client), settle: false);

      expect(find.text(fr.destinationLoading), findsOneWidget);
      expect(find.byType(TextField), findsNothing);

      pending.complete(page(sampleLandmarks));
      await tester.pumpAndSettle();
      expect(find.text(fr.destinationLoading), findsNothing);
      expect(find.byType(TextField), findsOneWidget);
    });

    testWidgets('premier lancement sans jeton ni copie : la liste se charge sans compte', (
      WidgetTester tester,
    ) async {
      final FakeApiClient client = clientReturning(sampleLandmarks);
      await pumpDestination(tester, overrides: overridesFor(client), height: 2400);

      expect(rows(), findsNWidgets(sampleLandmarks.length));
      expect(client.calls.single.authenticated, isFalse);
    });

    testWidgets('hors connexion avec copie : bandeau et liste utilisable', (WidgetTester tester) async {
      final ProviderContainer container = await pumpDestination(
        tester,
        overrides: overridesFor(offlineClient(), store: staleCopy()),
        height: 2400,
      );

      expect(
        find.text('Hors connexion. Seuls les repères enregistrés sont proposés.'),
        findsOneWidget,
      );
      expect(rows(), findsNWidgets(sampleLandmarks.length));
      expect(find.text(fr.destinationLoadError), findsNothing);

      await type(tester, 'port');
      await tester.tap(tile('port'));
      await tester.pump();
      expect(container.read(destinationSelectionProvider)!.id, 'port');
      expect(find.text(fr.destinationOfflineBanner), findsOneWidget);
    });

    testWidgets('première récupération impossible : erreur claire et « Réessayer »', (
      WidgetTester tester,
    ) async {
      bool online = false;
      final FakeApiClient client = FakeApiClient((RecordedCall call) async {
        if (!online) throw const NetworkUnavailable(NetworkFailure.unreachable);
        return page(sampleLandmarks);
      });
      await pumpDestination(tester, overrides: overridesFor(client), height: 2400);

      expect(find.text(fr.destinationLoadError), findsOneWidget);
      expect(find.byType(TextField), findsNothing);
      expect(find.text(fr.destinationRetry), findsOneWidget);
      expect(find.text(fr.destinationOfflineBanner), findsNothing);

      online = true;
      await tester.tap(find.text(fr.destinationRetry));
      await tester.pumpAndSettle();

      expect(find.text(fr.destinationLoadError), findsNothing);
      expect(rows(), findsNWidgets(sampleLandmarks.length));
    });
  });

  group('accessibilité', () {
    testWidgets('zones tactiles d\'au moins 48 dp', (WidgetTester tester) async {
      await pumpDestination(
        tester,
        overrides: overridesFor(clientReturning(sampleLandmarks)),
        height: 2400,
      );
      for (final Element row in find.byType(InkWell).evaluate()) {
        final Size size = tester.getSize(find.byWidget(row.widget));
        expect(size.height, greaterThanOrEqualTo(48));
        expect(size.width, greaterThanOrEqualTo(48));
      }
      expect(tester.getSize(find.byType(TextField)).height, greaterThanOrEqualTo(48));
    });

    testWidgets('zone tactile du bouton « Réessayer » d\'au moins 48 dp', (WidgetTester tester) async {
      await pumpDestination(tester, overrides: overridesFor(offlineClient()));
      expect(
        tester.getSize(find.widgetWithText(TextButton, fr.destinationRetry)).height,
        greaterThanOrEqualTo(48),
      );
    });

    testWidgets('130 % de taille de texte : aucun débordement, liste et recherche utilisables', (
      WidgetTester tester,
    ) async {
      await pumpDestination(
        tester,
        overrides: overridesFor(offlineClient(), store: staleCopy()),
        textScale: 1.3,
      );
      expect(tester.takeException(), isNull);
      expect(find.text(fr.destinationOfflineBanner), findsOneWidget);

      await type(tester, 'marche');
      expect(tester.takeException(), isNull);
      // À 130 %, la carte et le départ repoussent les résultats sous le pli : la liste défile jusqu'à eux.
      await tester.scrollUntilVisible(
        tile('marche-saint-maur'),
        100,
        scrollable: find.descendant(
          of: find.byKey(const ValueKey<String>('destination-list')),
          matching: find.byType(Scrollable),
        ).first, // la liste elle-même ; le champ de recherche a aussi son Scrollable
      );
      expect(tile('marche-saint-maur'), findsOneWidget);
      for (final Element row in rows().evaluate()) {
        expect(tester.getSize(find.byWidget(row.widget)).height, greaterThanOrEqualTo(48));
      }

      await type(tester, 'xyz');
      expect(tester.takeException(), isNull);
      expect(find.text(fr.destinationNoMatch), findsOneWidget);
    });

    testWidgets('chaque repère est un bouton lu avec son nom et son quartier', (
      WidgetTester tester,
    ) async {
      final SemanticsHandle handle = tester.ensureSemantics();
      await pumpDestination(
        tester,
        overrides: overridesFor(clientReturning(sampleLandmarks)),
        height: 2400,
      );

      expect(
        find.bySemanticsLabel('Marché Saint-Maur, quartier Kandé'),
        findsOneWidget,
      );
      expect(find.bySemanticsLabel('Maison des jeunes'), findsOneWidget);
      handle.dispose();
    });
  });

  group('route', () {
    testWidgets('/destination est accessible sans session', (WidgetTester tester) async {
      usePhoneSurface(tester);
      // Le stockage des jetons est lu au démarrage (écran d'attente neutre) : un faux
      // le rend sans le trousseau du système.
      final ProviderContainer container = ProviderContainer(
        overrides: <Override>[
          ...overridesFor(clientReturning(sampleLandmarks)),
          tokenStoreProvider.overrideWithValue(MemoryTokenStore()),
        ],
      );
      addTearDown(container.dispose);
      await tester.pumpWidget(
        UncontrolledProviderScope(container: container, child: const PassagerApp()),
      );
      await tester.pumpAndSettle();

      container.read(appRouterProvider).go(destinationRoutePath);
      await tester.pumpAndSettle();

      expect(find.text(fr.destinationTitle), findsOneWidget);
      expect(find.byType(TextField), findsOneWidget);
    });
  });
}
