import '../../l10n/generated/app_localizations.dart';
import 'hailed_models.dart';

/// Texte d'un refus ou d'un échec de la course hélée, d'après le fichier de
/// traduction.
String hailedFailureText(AppLocalizations l10n, HailedFailure? failure) => switch (failure) {
  HailedFailure.noOpenShift => l10n.hailedFailureNoOpenShift,
  HailedFailure.rideInProgress => l10n.hailedFailureRideInProgress,
  HailedFailure.forbidden => l10n.hailedFailureForbidden,
  HailedFailure.sessionRequired => l10n.hailedFailureSessionRequired,
  HailedFailure.outsideServiceArea => l10n.hailedFailureOutsideServiceArea,
  HailedFailure.dropoffNotEditable => l10n.hailedFailureDropoffNotEditable,
  HailedFailure.notFound => l10n.hailedFailureNotFound,
  HailedFailure.refused => l10n.hailedFailureRefused,
  HailedFailure.network => l10n.hailedFailureNetwork,
  HailedFailure.dropoffNotSent => l10n.hailedFailureDropoffNotSent,
  // Hors d'un refus du cœur, l'état est incertain : on n'affirme pas « refusé ».
  HailedFailure.unexpected || null => l10n.hailedFailureUnexpected,
};

/// Texte d'un échec de la destination, propre à son contexte : la course est déjà
/// démarrée. [reading] : lecture des repères (rien n'a été envoyé) ; sinon,
/// enregistrement de la destination.
String dropoffFailureText(AppLocalizations l10n, HailedFailure? failure, {required bool reading}) =>
    switch (failure) {
      HailedFailure.forbidden => l10n.hailedFailureDropoffForbidden,
      HailedFailure.network => l10n.hailedFailureNetwork,
      HailedFailure.unexpected || HailedFailure.refused || null when reading =>
        l10n.hailedFailureLandmarksUnexpected,
      _ => hailedFailureText(l10n, failure),
    };
