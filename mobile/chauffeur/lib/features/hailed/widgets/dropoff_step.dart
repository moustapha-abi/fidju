import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';

import '../../../l10n/generated/app_localizations.dart';
import '../../ride/widgets/ride_button.dart';
import '../hailed_models.dart';
import '../hailed_screen.dart' show dropoffFailureText;
import '../hailed_state.dart';
import 'hailed_parts.dart';

/// Corps et gestes d'une étape de la saisie de la destination.
class DropoffStepContent {
  const DropoffStepContent({required this.body, this.actions = const <Widget>[]});

  final Widget body;
  final List<Widget> actions;
}

/// Étape de la saisie de la destination par un repère (lecture des repères en cours,
/// lecture en échec, liste des repères, envoi en cours), partagée par l'écran « Course
/// hélée » et par « En course » d'une course hélée reprise (L1-RID-03).
///
/// Rend `null` hors de ces étapes (aucune saisie, destination en file ou refusée) : l'appelant
/// affiche alors son propre écran. [pill] est la pastille du statut, [onRetry] relit les
/// repères, [onLater] referme la liste sans rien envoyer et [onChoose] envoie le repère touché.
DropoffStepContent? dropoffStepContent(
  BuildContext context, {
  required DropoffStep step,
  required List<Landmark> landmarks,
  required HailedFailure? failure,
  required String? traceId,
  required Widget pill,
  required VoidCallback onRetry,
  required VoidCallback onLater,
  required ValueChanged<Landmark> onChoose,
}) {
  final AppLocalizations l10n = AppLocalizations.of(context);
  final TextTheme theme = FidjuTypography.of(context);
  switch (step) {
    case DropoffStep.loading:
      return DropoffStepContent(
        body: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: <Widget>[
            pill,
            Padding(
              padding: const EdgeInsets.symmetric(vertical: FidjuSpacing.xxxl),
              child: Center(child: HailedBusy(message: l10n.hailedLandmarksLoading)),
            ),
          ],
        ),
      );
    case DropoffStep.sending:
      return DropoffStepContent(
        body: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: <Widget>[
            pill,
            Padding(
              padding: const EdgeInsets.symmetric(vertical: FidjuSpacing.xxxl),
              child: Center(child: HailedBusy(message: l10n.hailedDropoffSending)),
            ),
          ],
        ),
      );
    case DropoffStep.loadFailed:
      return DropoffStepContent(
        body: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: <Widget>[
            pill,
            const SizedBox(height: FidjuSpacing.lg),
            HailedNotice(
              icon: Icons.error_outline,
              title: l10n.hailedLandmarksFailedTitle,
              text: dropoffFailureText(l10n, failure, reading: true),
              traceId: traceId,
            ),
          ],
        ),
        actions: <Widget>[
          RideButton(label: l10n.hailedRetry, onPressed: onRetry),
          HailedOutlineButton(label: l10n.hailedDropoffLater, onPressed: onLater),
        ],
      );
    case DropoffStep.choosing:
      return DropoffStepContent(
        body: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: <Widget>[
            pill,
            const SizedBox(height: FidjuSpacing.lg),
            Semantics(
              header: true,
              child: Text(
                l10n.hailedDropoffPickerTitle,
                style: theme.headlineLarge!.copyWith(color: FidjuColors.white),
              ),
            ),
            const SizedBox(height: FidjuSpacing.xs),
            Text(
              l10n.hailedDropoffPickerHint,
              style: theme.bodyLarge!.copyWith(color: FidjuColors.gray200),
            ),
            const SizedBox(height: FidjuSpacing.lg),
            if (landmarks.isEmpty)
              Text(
                l10n.hailedLandmarksEmpty,
                style: theme.bodyLarge!.copyWith(color: FidjuColors.white),
              ),
            for (final Landmark landmark in landmarks) ...<Widget>[
              HailedLandmarkRow(
                name: landmark.name,
                neighborhood: landmark.neighborhood,
                semanticLabel: l10n.hailedLandmarkChoose(landmark.name),
                onPressed: () => onChoose(landmark),
              ),
              const SizedBox(height: FidjuSpacing.sm),
            ],
          ],
        ),
        actions: <Widget>[HailedOutlineButton(label: l10n.hailedDropoffLater, onPressed: onLater)],
      );
    case DropoffStep.none:
    case DropoffStep.queued:
    case DropoffStep.refused:
      return null;
  }
}
