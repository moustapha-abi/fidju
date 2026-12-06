import 'dart:async';

import 'package:flutter/material.dart';

import '../../../l10n/generated/app_localizations.dart';
import '../alert_screen.dart';
import 'alert_button.dart';

/// Bouton « Alerte » des écrans « En course » (course attribuée et course hélée) :
/// rouge, 64 dp, toujours le dernier bouton de l'écran (charte, gabarit « course »).
/// Il n'envoie rien : il ouvre la confirmation (L1-SAF-01).
///
/// À poser seulement pour une course `EN_COURSE`.
class AlertEntryButton extends StatelessWidget {
  const AlertEntryButton({super.key, required this.rideId, this.hailed = false});

  final String rideId;

  /// Course hélée : la confirmation ne nomme pas de passager.
  final bool hailed;

  @override
  Widget build(BuildContext context) => AlertDangerButton(
    label: AppLocalizations.of(context).alertButton,
    onDark: true,
    onPressed: () => unawaited(openAlertScreen(context, rideId, hailed: hailed)),
  );
}
