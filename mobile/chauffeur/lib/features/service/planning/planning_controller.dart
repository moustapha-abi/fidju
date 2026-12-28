import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../shift_gateway.dart';
import 'planning_gateway.dart';
import 'planning_models.dart';
import 'planning_state.dart';

/// Planning du chauffeur sur l'accueil hors service (L1-DRV-04, partie 4).
///
/// - La lecture part à la création du contrôleur (accueil affiché) et se refait par
///   [refresh] ou au retour du réseau quand la dernière a échoué ou que le réseau avait
///   été perdu.
/// - À la perte du réseau, la version gardée est marquée ancienne ([PlanningState.offline])
///   jusqu'à la prochaine lecture réussie.
/// - Une lecture qui échoue garde la dernière version reçue pendant la session avec son
///   heure de réception ; sans version, rien n'est inventé ([PlanningState.shifts] reste
///   `null`, jamais une liste vide).
/// - L'état est en mémoire seulement, vidé à la fin de session (`ServiceScopeListener`).
class PlanningController extends Notifier<PlanningState> {
  StreamSubscription<bool>? _online;

  /// Jeton de la construction en cours : le contrôleur peut être reconstruit (fin de
  /// session) pendant une lecture ; une réponse lancée sous un autre jeton est écartée.
  Object _build = Object();

  /// Dernier état annoncé du réseau, et nombres de pertes et de retours annoncés : une
  /// coupure ou un retour survenu pendant une lecture ne doit pas être oublié.
  bool _down = false;
  int _losses = 0;
  int _returns = 0;

  @override
  PlanningState build() {
    _build = Object();
    ref.watch(planningGatewayProvider);
    ref.onDispose(() => unawaited(_online?.cancel()));
    _watchNetwork();
    // Après le retour de build : l'état initial existe quand la lecture le modifie.
    unawaited(Future<void>.microtask(_load));
    return const PlanningState(loading: true);
  }

  PlanningGateway get _gateway => ref.read(planningGatewayProvider);

  /// Marque la version gardée à la perte du réseau et relit à son retour. Un réseau
  /// non fourni (tests, app sans file) ne gêne pas l'écran.
  void _watchNetwork() {
    try {
      _online = ref
          .read(networkStatusProvider)
          .onlineChanges
          .listen(
            (bool online) {
              _down = !online;
              if (!online) {
                _losses++;
                state = state.copyWith(offline: true);
                return;
              }
              _returns++;
              if (state.failed || state.offline) unawaited(refresh());
            },
            // Surveillance du réseau indisponible : le bouton « Actualiser le planning » reste.
            onError: (Object _) {},
          );
    } on Object {
      _online = null;
    }
  }

  /// Relit le planning ; sans effet pendant une lecture.
  Future<void> refresh() async {
    if (state.loading) return;
    state = state.copyWith(loading: true);
    await _load();
  }

  Future<void> _load() async {
    final Object build = _build;
    // Réponse d'une construction précédente (session terminée entre-temps) : écartée.
    bool current() => ref.mounted && identical(build, _build);
    final int losses = _losses;
    final int returns = _returns;
    try {
      final List<PlannedShift> shifts = await _gateway.load();
      if (!current()) return;
      // Réseau perdu pendant la lecture et pas revenu : la version reste marquée.
      state = PlanningState(
        shifts: shifts,
        receivedAt: ref.read(serviceClockProvider)(),
        offline: _down && losses != _losses,
      );
    } on Object {
      // Coupure, refus du cœur ou réponse illisible : on garde la dernière version.
      if (!current()) return;
      state = state.copyWith(loading: false, failed: true);
      // Réseau revenu pendant cette lecture : son annonce n'a pas pu la relancer.
      if (!_down && returns != _returns) await refresh();
    }
  }
}

/// Planning du chauffeur connecté, pour la session en cours.
final NotifierProvider<PlanningController, PlanningState> planningControllerProvider =
    NotifierProvider<PlanningController, PlanningState>(PlanningController.new);
