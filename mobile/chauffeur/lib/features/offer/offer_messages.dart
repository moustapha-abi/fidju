import '../../l10n/generated/app_localizations.dart';
import 'offer_models.dart';

/// Message qui suit la fin d'une proposition. L'écran Disponible l'affiche (maquette :
/// « Course refusée. », « Délai écoulé. ») ; l'écran de la course proposée le réutilise
/// tant qu'il n'est pas relié à Disponible.
String offerOutcomeMessage(AppLocalizations l10n, OfferOutcome outcome) => switch (outcome) {
  OfferOutcome.none => l10n.offerNone,
  OfferOutcome.declined => l10n.offerOutcomeDeclined,
  OfferOutcome.expired => l10n.offerOutcomeExpired,
  OfferOutcome.unavailable => l10n.offerOutcomeUnavailable,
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
