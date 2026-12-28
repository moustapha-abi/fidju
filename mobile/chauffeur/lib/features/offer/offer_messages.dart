import '../../l10n/generated/app_localizations.dart';
import 'offer_models.dart';
import 'offer_state.dart';

/// Message qui suit la fin d'une proposition, écrit seul sur l'écran Disponible, sans
/// bouton (maquette : « Course refusée. », « Délai écoulé. »).
String offerOutcomeMessage(AppLocalizations l10n, OfferOutcome outcome) => switch (outcome) {
  OfferOutcome.none => l10n.offerNone,
  OfferOutcome.declined => l10n.offerOutcomeDeclined,
  OfferOutcome.expired => l10n.offerOutcomeExpired,
  OfferOutcome.unavailable => l10n.offerOutcomeUnavailable,
  OfferOutcome.rideCancelled => l10n.cancelDone,
};

/// Texte d'un refus ou d'un échec de réponse à écrire au-dessus des boutons, `null`
/// pour les causes qui ont leur propre écran (délai écoulé, déjà traitée).
String? offerFailureMessage(AppLocalizations l10n, OfferFailure failure) => switch (failure) {
  OfferFailure.driverNotAvailable => l10n.offerNoticeDriverNotAvailable,
  OfferFailure.serverBusy => l10n.offerNoticeServerBusy,
  OfferFailure.inProgress => l10n.offerNoticeInProgress,
  OfferFailure.sessionRequired => l10n.offerNoticeSession,
  OfferFailure.forbidden => l10n.offerNoticeForbidden,
  OfferFailure.refused => l10n.offerNoticeRefused,
  OfferFailure.unexpected => l10n.offerNoticeUnexpected,
  OfferFailure.expired || OfferFailure.alreadyAnswered || OfferFailure.notFound => null,
};

/// Texte d'un échec de lecture de la proposition en attente : sans réseau, session ou
/// téléphone refusé, ou lecture impossible. Jamais de code technique.
String offerLoadFailedMessage(AppLocalizations l10n, OfferState state) {
  if (state.offline) return l10n.offerLoadFailedOffline;
  final OfferFailure? failure = state.failure;
  if (failure == OfferFailure.sessionRequired || failure == OfferFailure.forbidden) {
    return offerFailureMessage(l10n, failure!)!;
  }
  return l10n.offerLoadFailed;
}

/// Texte d'un échec de la relecture du service (la course attribuée n'a pas pu être vérifiée) :
/// sans réseau, session expirée, téléphone refusé, ou vérification impossible. Textes propres à
/// cette relecture : ils ne parlent pas d'une « course proposée ». Jamais de code technique.
String offerRecoverMessage(AppLocalizations l10n, {required bool offline, OfferFailure? failure}) {
  if (offline) return l10n.offerRecoverFailedOffline;
  if (failure == OfferFailure.sessionRequired) return l10n.offerNoticeSession;
  if (failure == OfferFailure.forbidden) return l10n.offerRecoverForbidden;
  return l10n.offerRecoverFailed;
}
