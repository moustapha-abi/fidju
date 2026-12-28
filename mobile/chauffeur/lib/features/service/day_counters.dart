import 'package:flutter_riverpod/flutter_riverpod.dart';

import 'close_gateway.dart';
import 'shift_summary.dart';

/// Compteurs du jour d'un service ouvert (L1-DRV-01, L1-PAY-01) : nombre de courses
/// et espèces à remettre, tels que le cœur les rend (`getShiftSummary`). Rien n'est
/// recalculé sur le téléphone.
class DayCounters {
  const DayCounters({this.shiftId, this.rideCount, this.cashCollectedXof});

  /// Service auquel appartiennent les valeurs ; `null` tant qu'aucun n'est connu.
  final String? shiftId;

  /// Courses terminées ou payées du service ; `null` si jamais lue pendant ce service.
  final int? rideCount;

  /// Espèces à remettre, en francs CFA entiers ; `null` si jamais lues.
  final int? cashCollectedXof;

  /// Règle d'affichage après une lecture (choix à confirmer par le product owner
  /// titulaire, question ouverte de l'issue #579) : une lecture réussie remplace les
  /// valeurs ; une lecture en échec, sans réseau, ou qui ne concerne pas un service
  /// ouvert garde la dernière valeur lue pendant ce service, et à défaut rien
  /// (le tiret « — »). Aucune valeur n'est jamais inventée ni calculée localement.
  /// Pour changer la règle, ne modifier que cette méthode.
  DayCounters afterRead(String shiftId, ShiftSummary? read) {
    if (read == null || read.closed || read.shiftId != shiftId) return this;
    return DayCounters(
      shiftId: shiftId,
      rideCount: read.rideCount,
      cashCollectedXof: read.cashCollectedXof,
    );
  }
}

/// Lit les compteurs du jour au cœur. Une lecture en échec ne lève jamais : le
/// 401 ou le 403 est traité par la gestion de session du client d'API (fin de session,
/// donc remise à zéro de cet état par `ServiceScopeListener`).
class DayCountersController extends Notifier<DayCounters> {
  /// Rang de la dernière lecture lancée : une réponse plus ancienne est ignorée.
  int _generation = 0;

  @override
  DayCounters build() {
    ref.onDispose(() {
      // `invalidate` (fin de session) exécute ce rappel tout de suite mais ne passe
      // `ref.mounted` à faux qu'à la destruction réelle, et `build` ne tourne qu'à la
      // lecture suivante : le rang avance donc ici, pour qu'une réponse arrivée entre
      // l'invalidation et la reconstruction soit déjà tenue pour tardive.
      _generation++;
    });
    // Le rang avance aussi à chaque reconstruction.
    _generation++;
    return const DayCounters();
  }

  /// Relit les compteurs du service [shiftId]. Un autre service que celui connu
  /// repart de rien : les valeurs d'un service précédent ne sont jamais montrées.
  Future<void> refresh(String shiftId) async {
    final int generation = ++_generation;
    if (state.shiftId != shiftId) state = DayCounters(shiftId: shiftId);
    final CloseGateway gateway = ref.read(closeGatewayProvider);
    ShiftSummary? read;
    try {
      read = await gateway.readSummary(shiftId);
    } on Object {
      // Coupure ou refus : la dernière valeur lue reste, rien n'est inventé.
      read = null;
    }
    if (!ref.mounted || generation != _generation) return;
    state = state.afterRead(shiftId, read);
  }

  /// Relit les compteurs du service déjà connu (écran « Course payée » : le service
  /// a été vu sur « Disponible »). Sans service connu, rien n'est lu.
  Future<void> refreshCurrent() async {
    final String? shiftId = state.shiftId;
    if (shiftId == null) return;
    await refresh(shiftId);
  }
}

final NotifierProvider<DayCountersController, DayCounters> dayCountersProvider =
    NotifierProvider<DayCountersController, DayCounters>(DayCountersController.new);
