import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../alert/alert_controller.dart';
import '../cancel/cancel_controller.dart';
import '../hailed/hailed_controller.dart';
import '../hailed/resumed_dropoff_controller.dart';
import '../offer/offer_controller.dart';
import '../payment/cash_controller.dart';
import '../payment/cash_reminder.dart';
import '../payment/wave_qr_availability.dart';
import '../payment/wave_qr_controller.dart';
import '../queue/queue_controller.dart';
import '../report/lost_report.dart';
import '../report/report_controller.dart';
import '../ride/ride_controller.dart';
import 'close_controller.dart';
import 'day_counters.dart';
import 'identity/connected_driver_controller.dart';
import 'identity/connected_driver_store.dart';
import 'planning/planning_controller.dart';
import 'service_controller.dart';
import 'service_to_settle_store.dart';

/// Vide l'état du service (service ouvert, relevé saisi, récapitulatif, course hélée),
/// celui de la proposition de course (dont les clés d'idempotence, gardées en mémoire
/// seulement) et celui de la course suivie (dont la relecture du paiement Wave) quand la
/// session prend fin ou change de compte : le chauffeur suivant ne retrouve rien
/// de celui d'avant (réserve R2 de l'avis de conformité de la PR #392).
///
/// Même vidage pour l'annulation (motif saisi, clé d'idempotence), le signalement d'un passager
/// (texte saisi, clé d'idempotence, courses déjà signalées), l'encaissement en espèces, le paiement Wave QR et l'alerte (course,
/// montants, clés d'idempotence gardés en mémoire) et pour la vue « En attente d'envoi »
/// (`queueControllerProvider`). Ce dernier ne vide que l'état en mémoire de l'écran : la
/// file locale persistée sur le téléphone n'est ni supprimée ni modifiée (ADR 0014), et
/// l'invalidation n'annule aucun envoi déjà parti ni n'en relance aucun (les contrôleurs
/// ne font qu'arrêter leurs abonnements). `closedRecapProvider` n'est PAS vidé ici : le
/// récapitulatif doit rester lisible après la fin de session qui suit la fermeture.
class ServiceScopeListener implements UserScopeListener {
  const ServiceScopeListener(this._ref);

  final Ref _ref;

  /// Déconnexion volontaire ou autre compte : la trace du service à solder est effacée. L'effacement est mis en
  /// file d'abord (le stockage passe les opérations dans l'ordre : toute relecture de la trace après la
  /// reconstruction passe après lui), puis les contrôleurs sont remis à zéro tout de suite, sans attendre le
  /// stockage, et l'effacement est attendu en dernier.
  @override
  Future<void> onUserChanged() async {
    final Future<void> cleared = _ref.read(serviceToSettleStoreProvider).clear();
    // Nom du chauffeur d'avant : effacé du téléphone (issue #837).
    final Future<void> forgotten = _ref.read(connectedDriverStoreProvider).clear();
    _reset();
    await cleared;
    await forgotten;
  }

  @override
  Future<void> onSessionExpired() async {
    // Session expirée : la trace ne survit pas non plus (aucune source écrite ne dit qu'un chauffeur qui se
    // reconnecte plus tard reprend un solde). Mise en file avant la remise à zéro, mais NON attendue : cet appel
    // peut venir de la construction du contrôleur de session (jetons illisibles au démarrage), et une relecture
    // de la trace déjà en file attend la fin de cette construction : l'attendre ici bloquerait les deux.
    unawaited(_ref.read(serviceToSettleStoreProvider).clear());
    // Nom du chauffeur : effacé à toute fin de session, sans lecture de la session.
    unawaited(_ref.read(connectedDriverStoreProvider).clear());
    _reset();
  }

  void _reset() {
    _ref
      ..invalidate(serviceControllerProvider)
      ..invalidate(closeControllerProvider)
      // Les compteurs du jour du chauffeur d'avant ne sont jamais montrés au suivant.
      ..invalidate(dayCountersProvider)
      ..invalidate(hailedControllerProvider)
      // Destination d'une course hélée reprise : repère et clé d'idempotence du compte d'avant.
      ..invalidate(resumedDropoffControllerProvider)
      ..invalidate(offerControllerProvider)
      // « Actualiser » d'une relecture du service en échec : jamais montré au chauffeur suivant.
      ..invalidate(offerRecoverNoticeProvider)
      // La course à reprendre du chauffeur d'avant n'est jamais reprise par le suivant.
      ..invalidate(offerResumeRideIdProvider)
      // La course et sa relecture du paiement Wave s'arrêtent avec la session.
      ..invalidate(rideControllerProvider)
      // Encaissement, paiement Wave QR, alerte : course, montants et clés d'idempotence.
      ..invalidate(cashControllerProvider)
      ..invalidate(waveQrControllerProvider)
      // Refus du cœur de la déclaration Wave (réglage inactif) : propre au chauffeur d'avant.
      ..invalidate(waveQrRefusedShiftProvider)
      ..invalidate(waveQrRefusedNoticeProvider)
      ..invalidate(alertControllerProvider)
      // Annulation : motif saisi (donnée personnelle possible) et clé d'idempotence, en mémoire.
      ..invalidate(cancelControllerProvider)
      // Signalement d'un passager : texte saisi (donnée personnelle possible), clé
      // d'idempotence et courses déjà signalées, en mémoire.
      ..invalidate(reportControllerProvider)
      ..invalidate(reportedRidesProvider)
      // Avis d'un signalement resté sans suite : course et repère du compte d'avant.
      ..invalidate(lostReportProvider)
      // Vue de la file : état en mémoire seulement, la file persistée reste intacte.
      ..invalidate(queueControllerProvider)
      // Planning gardé en mémoire (dernière version reçue) : le chauffeur suivant ne le voit pas.
      ..invalidate(planningControllerProvider)
      // Nom du chauffeur connecté, en mémoire : jamais montré au suivant.
      ..invalidate(connectedDriverProvider)
      // Rappel d'un encaissement en file : course et montant du compte d'avant, en mémoire.
      ..invalidate(queuedCashReminderProvider);
    // `invalidate` ne reconstruit le contrôleur qu'à la lecture suivante : une réponse
    // d'envoi arrivée entre-temps réécrirait l'état purgé (« payé » après la fin de
    // session). Les contrôleurs déjà créés sont donc relus tout de suite, ce qui fait
    // avancer leur génération ; ceux jamais créés ne le sont pas ici.
    if (_ref.exists(rideControllerProvider)) _ref.read(rideControllerProvider);
    if (_ref.exists(hailedControllerProvider)) _ref.read(hailedControllerProvider);
    if (_ref.exists(resumedDropoffControllerProvider)) _ref.read(resumedDropoffControllerProvider);
    if (_ref.exists(cashControllerProvider)) _ref.read(cashControllerProvider);
    if (_ref.exists(waveQrControllerProvider)) _ref.read(waveQrControllerProvider);
    if (_ref.exists(alertControllerProvider)) _ref.read(alertControllerProvider);
    if (_ref.exists(cancelControllerProvider)) _ref.read(cancelControllerProvider);
    if (_ref.exists(reportControllerProvider)) _ref.read(reportControllerProvider);
    if (_ref.exists(queueControllerProvider)) _ref.read(queueControllerProvider);
    if (_ref.exists(planningControllerProvider)) _ref.read(planningControllerProvider);
    if (_ref.exists(connectedDriverProvider)) _ref.read(connectedDriverProvider);
  }
}
