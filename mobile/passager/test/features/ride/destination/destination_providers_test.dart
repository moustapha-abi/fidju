import 'dart:io';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/features/ride/destination/destination_providers.dart';
import 'package:passager/features/ride/destination/landmark.dart';
import 'package:passager/features/ride/destination/landmark_store.dart';

import 'support.dart';

ProviderContainer containerFor(FakeApiClient client, MemoryStore store, {DateTime? now}) {
  final ProviderContainer container = ProviderContainer(
    overrides: overridesFor(client, store: store, clock: () => now ?? fixedNow),
  );
  addTearDown(container.dispose);
  return container;
}

Future<LandmarkCatalog> load(ProviderContainer container) =>
    container.read(landmarkCatalogProvider.future);

/// Laisse la récupération en arrière-plan se terminer.
Future<void> settle() async {
  for (int i = 0; i < 5; i++) {
    await Future<void>.delayed(Duration.zero);
  }
}

void main() {
  group('premier lancement, sans copie', () {
    test('charge la liste sans compte, l\'enregistre et ne marque pas hors connexion', () async {
      final FakeApiClient client = clientReturning(sampleLandmarks);
      final MemoryStore store = MemoryStore();
      final ProviderContainer container = containerFor(client, store);

      final LandmarkCatalog catalog = await load(container);

      expect(catalog.items, hasLength(sampleLandmarks.length));
      expect(catalog.offline, isFalse);
      expect(client.calls.every((RecordedCall c) => !c.authenticated), isTrue);
      expect(store.writes, 1);
      expect(store.stored!.fetchedAt, fixedNow);
    });

    test('sans réseau : erreur de première récupération, rien d\'enregistré', () async {
      final MemoryStore store = MemoryStore();
      final ProviderContainer container = containerFor(offlineClient(), store);

      await expectLater(load(container), throwsA(isA<NetworkUnavailable>()));

      expect(container.read(landmarkCatalogProvider).hasError, isTrue);
      expect(store.stored, isNull);
    });

    test('réessayer relance la récupération', () async {
      bool online = false;
      final FakeApiClient client = FakeApiClient((RecordedCall call) async {
        if (!online) throw const NetworkUnavailable(NetworkFailure.timeout);
        return page(sampleLandmarks);
      });
      final ProviderContainer container = containerFor(client, MemoryStore());
      await expectLater(load(container), throwsA(isA<NetworkUnavailable>()));

      online = true;
      container.read(landmarkCatalogProvider.notifier).retry();

      expect((await load(container)).items, hasLength(sampleLandmarks.length));
    });

    test('un disque qui refuse l\'écriture ne bloque pas la liste', () async {
      final ProviderContainer container = ProviderContainer(
        overrides: overridesFor(clientReturning(sampleLandmarks), store: _FailingStore()),
      );
      addTearDown(container.dispose);
      expect((await load(container)).items, hasLength(sampleLandmarks.length));
    });
  });

  group('copie locale', () {
    test('copie de moins d\'un jour : relue sans aucune requête', () async {
      final FakeApiClient client = offlineClient();
      final MemoryStore store = MemoryStore(
        StoredLandmarks(
          fetchedAt: fixedNow.subtract(const Duration(hours: 23)),
          items: sampleLandmarks,
        ),
      );
      final ProviderContainer container = containerFor(client, store);

      final LandmarkCatalog catalog = await load(container);
      await settle();

      expect(catalog.items, hasLength(sampleLandmarks.length));
      expect(client.calls, isEmpty);
      expect(container.read(landmarkCatalogProvider).requireValue.offline, isFalse);
    });

    test('copie de plus d\'un jour sans réseau : liste utilisable et bandeau hors connexion', () async {
      final FakeApiClient client = offlineClient();
      final MemoryStore store = MemoryStore(
        StoredLandmarks(
          fetchedAt: fixedNow.subtract(const Duration(days: 2)),
          items: sampleLandmarks,
        ),
      );
      final ProviderContainer container = containerFor(client, store);
      // Garde le fournisseur en vie pendant la récupération en arrière-plan.
      container.listen(landmarkCatalogProvider, (_, _) {});

      final LandmarkCatalog first = await load(container);
      expect(first.items, hasLength(sampleLandmarks.length));
      await settle();

      final LandmarkCatalog after = container.read(landmarkCatalogProvider).requireValue;
      expect(after.offline, isTrue);
      expect(after.items, hasLength(sampleLandmarks.length));
      expect(store.writes, 0, reason: 'la copie n\'est pas modifiée par un échec');
    });

    test('copie ancienne, réseau revenu : liste mise à jour et copie réécrite', () async {
      final FakeApiClient client = clientReturning(sampleLandmarks.sublist(0, 2));
      final MemoryStore store = MemoryStore(
        StoredLandmarks(
          fetchedAt: fixedNow.subtract(const Duration(days: 3)),
          items: sampleLandmarks,
        ),
      );
      final ProviderContainer container = containerFor(client, store);
      container.listen(landmarkCatalogProvider, (_, _) {});

      await load(container);
      await settle();

      final LandmarkCatalog after = container.read(landmarkCatalogProvider).requireValue;
      expect(after.items, hasLength(2));
      expect(after.offline, isFalse);
      expect(store.stored!.items, hasLength(2));
      expect(store.stored!.fetchedAt, fixedNow);
      expect(client.calls, hasLength(1));
    });

    test('copie ancienne, réponse refusée par le cœur : la copie reste affichée', () async {
      final FakeApiClient client = FakeApiClient(
        (RecordedCall call) async => throw const ApiProblem(status: 429),
      );
      final MemoryStore store = MemoryStore(
        StoredLandmarks(
          fetchedAt: fixedNow.subtract(const Duration(days: 3)),
          items: sampleLandmarks,
        ),
      );
      final ProviderContainer container = containerFor(client, store);
      container.listen(landmarkCatalogProvider, (_, _) {});

      await load(container);
      await settle();

      final LandmarkCatalog after = container.read(landmarkCatalogProvider).requireValue;
      expect(after.items, hasLength(sampleLandmarks.length));
      expect(after.offline, isFalse);
    });

    test('une copie datée du futur (horloge réglée) est redemandée', () async {
      final FakeApiClient client = clientReturning(sampleLandmarks);
      final MemoryStore store = MemoryStore(
        StoredLandmarks(fetchedAt: fixedNow.add(const Duration(days: 5)), items: sampleLandmarks),
      );
      final ProviderContainer container = containerFor(client, store);
      container.listen(landmarkCatalogProvider, (_, _) {});

      await load(container);
      await settle();

      expect(client.calls, hasLength(1));
    });
  });

  group('réévaluation à la réouverture (catalogue gardé en mémoire)', () {
    test('copie récente : aucune requête ; plus d\'un jour après : liste redemandée', () async {
      DateTime now = fixedNow;
      final FakeApiClient client = clientReturning(sampleLandmarks.sublist(0, 2));
      final MemoryStore store = MemoryStore(
        StoredLandmarks(fetchedAt: fixedNow.subtract(const Duration(hours: 1)), items: sampleLandmarks),
      );
      final ProviderContainer container = ProviderContainer(
        overrides: overridesFor(client, store: store, clock: () => now),
      );
      addTearDown(container.dispose);
      container.listen(landmarkCatalogProvider, (_, _) {});

      await load(container);
      await container.read(landmarkCatalogProvider.notifier).revalidate();
      await settle();
      expect(client.calls, isEmpty, reason: 'copie de moins d\'un jour');

      now = fixedNow.add(const Duration(days: 1));
      await container.read(landmarkCatalogProvider.notifier).revalidate();
      await settle();

      expect(client.calls, hasLength(1));
      expect(container.read(landmarkCatalogProvider).requireValue.items, hasLength(2));
      expect(store.stored!.fetchedAt, now);

      await container.read(landmarkCatalogProvider.notifier).revalidate();
      await settle();
      expect(client.calls, hasLength(1), reason: 'au plus une récupération réussie par jour');
    });

    test('hors connexion puis réseau revenu : le bandeau disparaît à la réouverture', () async {
      bool online = false;
      final FakeApiClient client = FakeApiClient((RecordedCall call) async {
        if (!online) throw const NetworkUnavailable(NetworkFailure.timeout);
        return page(sampleLandmarks);
      });
      final MemoryStore store = MemoryStore(
        StoredLandmarks(fetchedAt: fixedNow.subtract(const Duration(days: 2)), items: sampleLandmarks),
      );
      final ProviderContainer container = containerFor(client, store);
      container.listen(landmarkCatalogProvider, (_, _) {});

      await load(container);
      await settle();
      expect(container.read(landmarkCatalogProvider).requireValue.offline, isTrue);

      online = true;
      await container.read(landmarkCatalogProvider.notifier).revalidate();
      await settle();

      expect(container.read(landmarkCatalogProvider).requireValue.offline, isFalse);
      expect(store.stored!.fetchedAt, fixedNow);
    });
  });

  group('destination choisie', () {
    test('aucune au départ ; le choix expose id, nom et point', () {
      final ProviderContainer container = ProviderContainer();
      addTearDown(container.dispose);
      expect(container.read(destinationSelectionProvider), isNull);

      final Landmark chosen = sampleLandmarks.first;
      container.read(destinationSelectionProvider.notifier).select(chosen);

      final DestinationSelection? selection = container.read(destinationSelectionProvider);
      expect(selection, isNotNull);
      expect(selection!.id, chosen.id);
      expect(selection.name, chosen.name);
      expect(selection.point, chosen.point);

      container.read(destinationSelectionProvider.notifier).clear();
      expect(container.read(destinationSelectionProvider), isNull);
    });
  });
}

class _FailingStore implements LandmarkStore {
  @override
  Future<StoredLandmarks?> read() async => null;

  @override
  Future<void> write(StoredLandmarks stored) async =>
      throw const FileSystemException('disque plein');
}
