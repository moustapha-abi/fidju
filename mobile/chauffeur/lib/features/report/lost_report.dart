import 'package:flutter_riverpod/flutter_riverpod.dart';

import 'report_gateway.dart';
import 'report_state.dart';

/// Sort d'un signalement dont l'écran a été fermé parce qu'une course est passée devant.
enum LostReportKind {
  /// Aucune demande n'est partie : « Signalement non envoyé ».
  notSent,

  /// Demande partie sans réponse définitive : « Signalement non confirmé ».
  unconfirmed,

  /// Demande refusée par le cœur : « Signalement refusé ».
  refused,

  /// Enregistré pendant que la course passait : pas d'avis de perte, seulement le message
  /// « Signalement enregistré. FIDJU l'a reçu. » au retour sur « Disponible ».
  saved,
}

/// Avis à donner au chauffeur au retour sur « Disponible » (L1-SAF-02, proposition 66 du
/// design).
///
/// Ne porte que la course (identifiant, statut d'origine, repère de prise en charge) : ni le
/// texte du signalement, ni l'identité du passager. En mémoire vive seulement : jamais sur
/// le disque, jamais dans les journaux ([toString] ne reprend pas le repère) ; un
/// redémarrage de l'app le perd.
class LostReport {
  const LostReport({
    required this.kind,
    required this.rideId,
    required this.origin,
    this.pickupLabel,
    this.closingRideId,
    this.canRetake = false,
  });

  /// Avis d'après le parcours [report] au moment où la course [closingRideId] ferme l'écran ;
  /// `null` si aucun parcours n'est ouvert (session purgée).
  static LostReport? of(ReportState report, {String? closingRideId}) {
    final String? rideId = report.rideId;
    if (rideId == null) return null;
    final LostReportKind kind;
    bool canRetake = false;
    if (report.phase == ReportPhase.done) {
      kind = LostReportKind.saved;
    } else if (report.phase == ReportPhase.declined) {
      // Refus reçu après un envoi non confirmé : « non confirmé », sans reprise.
      kind = report.declineUnconfirmed ? LostReportKind.unconfirmed : LostReportKind.refused;
    } else if (report.failure == ReportFailure.refusedUnconfirmed) {
      kind = LostReportKind.unconfirmed;
    } else if (report.textLocked) {
      kind = LostReportKind.unconfirmed;
      canRetake = true;
    } else if (report.failure != null) {
      kind = LostReportKind.refused;
    } else {
      kind = LostReportKind.notSent;
      canRetake = true;
    }
    return LostReport(
      kind: kind,
      rideId: rideId,
      origin: report.origin,
      pickupLabel: report.pickupLabel,
      closingRideId: closingRideId,
      canRetake: canRetake,
    );
  }

  final LostReportKind kind;

  /// Course du signalement.
  final String rideId;

  final ReportOrigin origin;

  final String? pickupLabel;

  /// Course qui a fermé l'écran : l'accepter ne retire pas l'avis.
  final String? closingRideId;

  /// « Refaire le signalement » est offert ; sinon « J'ai compris » seul.
  final bool canRetake;

  LostReport _as(LostReportKind kind, {required bool canRetake}) => LostReport(
    kind: kind,
    rideId: rideId,
    origin: origin,
    pickupLabel: pickupLabel,
    closingRideId: closingRideId,
    canRetake: canRetake,
  );

  @override
  String toString() => 'LostReport(kind: ${kind.name})';
}

/// Dernier avis de signalement resté sans suite ; `null` : aucun. Un seul à la fois.
///
/// L'avis reste jusqu'à un de ses boutons, sans délai. Il est retiré dès qu'une course
/// suivante (après celle qui a fermé l'écran) est acceptée ou hélée, à la fermeture du
/// service, à la fin ou à l'expiration de la session et au changement de chauffeur
/// (`ServiceScopeListener`).
class LostReportNotifier extends Notifier<LostReport?> {
  @override
  LostReport? build() => null;

  /// Retient [lost]. [retaken] : avis « non confirmé » que l'écran fermé reprenait ; il
  /// compte comme précédent même s'il a été effacé entre-temps.
  void record(LostReport lost, {LostReport? retaken}) {
    final LostReport? previous = retaken ?? state;
    // Reprise d'un envoi non confirmé, fermée à son tour avant tout envoi : le premier a pu
    // être reçu, l'avis ne devient pas « non envoyé ».
    if (previous != null &&
        previous.rideId == lost.rideId &&
        previous.kind == LostReportKind.unconfirmed &&
        lost.kind == LostReportKind.notSent) {
      state = lost._as(LostReportKind.unconfirmed, canRetake: previous.canRetake);
      return;
    }
    // Reprise refusée d'un envoi non confirmé : le premier a pu être reçu, l'avis ne devient
    // pas « refusé », et la reprise n'est plus offerte.
    if (previous != null &&
        previous.rideId == lost.rideId &&
        previous.kind == LostReportKind.unconfirmed &&
        lost.kind == LostReportKind.refused) {
      state = lost._as(LostReportKind.unconfirmed, canRetake: false);
      return;
    }
    state = lost;
  }

  /// « Ne pas le refaire », « J'ai compris », fin du service ou du message.
  void clear() => state = null;

  /// Course acceptée ou attribuée.
  void rideAccepted(String rideId) {
    final LostReport? lost = state;
    if (lost == null || rideId == lost.closingRideId || rideId == lost.rideId) return;
    state = null;
  }

  /// Reprise envoyée et enregistrée : le message du signalement enregistré remplace l'avis.
  void retakeSaved(String rideId) {
    final LostReport? lost = state;
    if (lost == null || lost.rideId != rideId) return;
    state = lost._as(LostReportKind.saved, canRetake: false);
  }

  /// Reprise envoyée sans réponse : l'avis ne dit plus « non envoyé ».
  void retakeUnconfirmed(String rideId) {
    final LostReport? lost = state;
    if (lost == null || lost.rideId != rideId || lost.kind != LostReportKind.notSent) return;
    state = lost._as(LostReportKind.unconfirmed, canRetake: true);
  }

  /// Reprise refusée en gabarit « formulaire » : le chauffeur l'a lu, l'avis part.
  void retakeDeclined(String rideId) {
    if (state?.rideId == rideId) state = null;
  }
}

final NotifierProvider<LostReportNotifier, LostReport?> lostReportProvider =
    NotifierProvider<LostReportNotifier, LostReport?>(LostReportNotifier.new);
