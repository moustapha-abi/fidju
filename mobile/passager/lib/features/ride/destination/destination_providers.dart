import 'dart:async';
import 'dart:io';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:path_provider/path_provider.dart';

import 'landmark.dart';
import 'landmark_api.dart';
import 'landmark_store.dart';

/// Durée après laquelle la copie locale est redemandée au cœur : au plus une
/// récupération par jour (paramètre de l'app, pas une règle métier).
const Duration landmarkRefreshInterval = Duration(days: 1);

/// Client d'API des repères. Les appels partent sans jeton (voir [LandmarkApi]).
final Provider<LandmarkApi> landmarkApiProvider = Provider<LandmarkApi>((Ref ref) {
  final ApiClient client = ApiClient(config: ApiConfig.fromEnvironment());
  ref.onDispose(client.close);
  return LandmarkApi(client);
});

/// Copie locale des repères (fichier JSON du dossier de support de l'app).
final Provider<LandmarkStore> landmarkStoreProvider = Provider<LandmarkStore>(
  (Ref ref) => const FileLandmarkStore(getApplicationSupportDirectory),
);

/// Horloge de l'écran, remplaçable en test.
final Provider<DateTime Function()> landmarkClockProvider = Provider<DateTime Function()>(
  (Ref ref) => DateTime.now,
);

/// Liste des repères affichable, avec l'indication « hors connexion ».
class LandmarkCatalog {
  /// Crée un catalogue.
  const LandmarkCatalog({required this.items, this.offline = false});

  /// Repères connus, dans l'ordre reçu.
  final List<Landmark> items;

  /// Vrai si la mise à jour de la copie a échoué faute de réseau : seuls les
  /// repères enregistrés sont proposés.
  final bool offline;
}

/// Charge les repères : copie locale d'abord, réseau seulement si la copie
/// manque ou a plus d'un jour.
///
/// - Copie récente : aucune requête.
/// - Copie ancienne : la copie s'affiche aussitôt ; la liste est redemandée en
///   arrière-plan. Sans réseau, la copie reste utilisable (`offline` vrai) ;
///   toute autre erreur laisse la copie telle quelle.
/// - Aucune copie : état de chargement, puis liste récupérée, ou erreur de
///   première récupération (sans réseau, par exemple).
class LandmarkCatalogNotifier extends AsyncNotifier<LandmarkCatalog> {
  @override
  Future<LandmarkCatalog> build() async {
    final StoredLandmarks? stored = await ref.read(landmarkStoreProvider).read();
    final DateTime now = ref.read(landmarkClockProvider)();
    if (stored != null) {
      final Duration age = now.difference(stored.fetchedAt);
      if (age.isNegative || age >= landmarkRefreshInterval) {
        unawaited(_refresh(stored));
      }
      return LandmarkCatalog(items: stored.items);
    }
    final List<Landmark> items = await ref.read(landmarkApiProvider).listAll();
    await _save(items);
    return LandmarkCatalog(items: items);
  }

  /// Relance la première récupération après une erreur.
  void retry() => ref.invalidateSelf();

  /// Réévalue la copie à chaque ouverture de l'écran et au retour de l'app au
  /// premier plan : la liste est redemandée si la copie a plus d'un jour (ou
  /// est datée du futur), y compris après un échec faute de réseau, puisque
  /// l'échec ne réécrit pas la copie. Une copie récente ne déclenche aucune
  /// requête : au plus une récupération réussie par jour.
  Future<void> revalidate() async {
    if (!state.hasValue || state.isLoading || _refreshing) return;
    final StoredLandmarks? stored = await ref.read(landmarkStoreProvider).read();
    if (stored == null || !ref.mounted) return;
    final Duration age = ref.read(landmarkClockProvider)().difference(stored.fetchedAt);
    if (age.isNegative || age >= landmarkRefreshInterval) await _refresh(stored);
  }

  bool _refreshing = false;

  Future<void> _refresh(StoredLandmarks stored) async {
    if (_refreshing) return;
    _refreshing = true;
    try {
      await _fetchOverCopy(stored);
    } finally {
      _refreshing = false;
    }
  }

  Future<void> _fetchOverCopy(StoredLandmarks stored) async {
    // Laisse `build` rendre la copie avant de publier un nouvel état.
    await Future<void>.delayed(Duration.zero);
    try {
      final List<Landmark> items = await ref.read(landmarkApiProvider).listAll();
      await _save(items);
      if (ref.mounted) state = AsyncData<LandmarkCatalog>(LandmarkCatalog(items: items));
    } on NetworkUnavailable {
      if (ref.mounted) {
        state = AsyncData<LandmarkCatalog>(LandmarkCatalog(items: stored.items, offline: true));
      }
    } on ApiProblem {
      // Le cœur refuse ou limite l'appel : la copie reste la liste affichée.
    } on FormatException {
      // Réponse invalide : la copie reste la liste affichée.
    }
  }

  Future<void> _save(List<Landmark> items) async {
    try {
      await ref
          .read(landmarkStoreProvider)
          .write(StoredLandmarks(fetchedAt: ref.read(landmarkClockProvider)(), items: items));
    } on FileSystemException {
      // La copie est un confort : un disque plein ne bloque pas l'écran.
    }
  }
}

/// Liste des repères pour l'écran « Où allez-vous ? ». Aucune relance
/// automatique : l'état d'erreur propose « Réessayer ».
final AsyncNotifierProvider<LandmarkCatalogNotifier, LandmarkCatalog> landmarkCatalogProvider =
    AsyncNotifierProvider<LandmarkCatalogNotifier, LandmarkCatalog>(
      LandmarkCatalogNotifier.new,
      retry: (int retryCount, Object error) => null,
    );

/// Destination choisie, lue par l'écran suivant (prix et paiement).
class DestinationSelectionNotifier extends Notifier<DestinationSelection?> {
  @override
  DestinationSelection? build() => null;

  /// Retient le repère choisi.
  void select(Landmark landmark) => state = DestinationSelection.fromLandmark(landmark);

  /// Oublie la destination.
  void clear() => state = null;
}

/// Destination choisie : `null` tant que le passager n'a pas choisi de repère.
final NotifierProvider<DestinationSelectionNotifier, DestinationSelection?>
destinationSelectionProvider =
    NotifierProvider<DestinationSelectionNotifier, DestinationSelection?>(
      DestinationSelectionNotifier.new,
    );
