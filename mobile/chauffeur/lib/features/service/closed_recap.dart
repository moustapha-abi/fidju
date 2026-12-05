import 'package:flutter_riverpod/flutter_riverpod.dart';

import 'close_gateway.dart';
import 'shift_models.dart';
import 'shift_summary.dart';

/// Récapitulatif d'un service fermé par le cœur, gardé en mémoire le temps de
/// l'afficher après la fin de session (ADR 0010, contrat `closeShift`).
class ClosedRecap {
  const ClosedRecap({
    required this.summary,
    this.vehicle,
    this.startOdometerKm,
    this.endOdometerKm,
    this.signingOut = false,
    this.signedOut = false,
    this.signOutFailed = false,
  });

  final ShiftSummary summary;
  final VehicleInfo? vehicle;
  final int? startOdometerKm;
  final int? endOdometerKm;

  /// Fin de session en cours.
  final bool signingOut;

  /// La session du chauffeur est terminée.
  final bool signedOut;

  /// La fin de session a échoué : le chauffeur peut réessayer.
  final bool signOutFailed;

  ClosedRecap copyWith({bool? signingOut, bool? signedOut, bool? signOutFailed}) => ClosedRecap(
    summary: summary,
    vehicle: vehicle,
    startOdometerKm: startOdometerKm,
    endOdometerKm: endOdometerKm,
    signingOut: signingOut ?? this.signingOut,
    signedOut: signedOut ?? this.signedOut,
    signOutFailed: signOutFailed ?? this.signOutFailed,
  );
}

/// Récapitulatif affiché après la fermeture, et fin de session du chauffeur.
///
/// Ce fournisseur n'est volontairement **pas** vidé par `ServiceScopeListener` :
/// la session se termine dès que le cœur a accepté la fermeture, et le
/// récapitulatif doit rester lisible après. Il n'est jamais écrit sur
/// l'appareil ; il disparaît au geste « Terminer », à toute nouvelle connexion
/// ([clearAfterSignOut]) et à la fermeture de l'app.
class ClosedRecapController extends Notifier<ClosedRecap?> {
  @override
  ClosedRecap? build() => null;

  /// Affiche le récapitulatif et met fin à la session, sans geste du chauffeur.
  /// Sans effet si un récapitulatif est déjà affiché.
  Future<void> begin(ClosedRecap recap) async {
    if (state != null) return;
    state = recap.copyWith(signingOut: true, signedOut: false, signOutFailed: false);
    await _signOut();
  }

  /// « Terminer » après un échec de la fin de session : nouvel essai.
  Future<void> retrySignOut() async {
    final ClosedRecap? current = state;
    if (current == null || !current.signOutFailed || current.signingOut) return;
    state = current.copyWith(signingOut: true, signOutFailed: false);
    await _signOut();
  }

  Future<void> _signOut() async {
    // Lu avant l'attente : la fin de session invalide d'autres états, jamais celui-ci.
    final Future<void> Function() signOut = ref.read(driverSignOutProvider);
    try {
      await signOut();
    } on Object {
      if (!ref.mounted) return;
      state = state?.copyWith(signingOut: false, signOutFailed: true);
      return;
    }
    if (!ref.mounted) return;
    state = state?.copyWith(signingOut: false, signedOut: true);
  }

  /// « Terminer » une fois déconnecté : le récapitulatif disparaît.
  void dismiss() {
    final ClosedRecap? current = state;
    if (current == null || !current.signedOut) return;
    state = null;
  }

  /// Nouvelle connexion : un récapitulatif déjà déconnecté ne survit pas.
  void clearAfterSignOut() {
    if (state?.signedOut ?? false) state = null;
  }
}

/// Récapitulatif du service fermé, `null` quand rien n'est à montrer.
final NotifierProvider<ClosedRecapController, ClosedRecap?> closedRecapProvider =
    NotifierProvider<ClosedRecapController, ClosedRecap?>(ClosedRecapController.new);
