import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../l10n/generated/app_localizations.dart';
import '../service/widgets/service_button.dart';
import '../service/widgets/service_notice.dart';
import '../service/widgets/service_scaffold.dart';
import 'tracking_providers.dart';

/// États d'exception « Position introuvable » et « Localisation coupée » de l'écran
/// « Disponible » (maquette `c_gps`, L1-TRK-01, partie mobile 2).
///
/// Gabarit feuille blanche : pictogramme rond jaune, titre, texte, consigne pour
/// « introuvable », puis les boutons de la maquette :
/// - introuvable : « Réessayer la position » (principal) ;
/// - coupée : « Ouvrir les réglages de position » (principal) et « Réessayer la
///   position » (secondaire).
///
/// Autorisation refusée (choix ouvert : la maquette n'a pas de variante) : même gabarit que
/// « Localisation coupée », avec le texte existant du refus et l'ouverture des réglages de
/// l'app.
///
/// Rien ici n'affirme que le service est fermé ni qu'aucune course ne sera proposée
/// (proposition 31 non tranchée). « Réessayer » fait une lecture immédiate par appui,
/// seulement pendant un service ouvert avec une cadence reçue du cœur ; la cadence reprend
/// ensuite de ce point, sans autre mesure ni autre envoi. L'écran revient à « Disponible » dès que le suivi retrouve une position.
class PositionProblemView extends ConsumerStatefulWidget {
  const PositionProblemView({
    super.key,
    required this.problem,
    this.vehicleTitle,
    this.vehicleSubtitle,
  });

  final PositionProblem problem;

  /// En-tête du gabarit, comme sur les autres écrans du service.
  final String? vehicleTitle;
  final String? vehicleSubtitle;

  @override
  ConsumerState<PositionProblemView> createState() => _PositionProblemViewState();
}

class _PositionProblemViewState extends ConsumerState<PositionProblemView> {
  bool _retrying = false;

  Future<void> _retry() async {
    if (_retrying) return;
    setState(() => _retrying = true);
    try {
      await ref.read(positionRetryProvider)();
    } on Object {
      // La lecture a échoué : l'écran reste, le chauffeur peut réessayer.
    } finally {
      if (mounted) setState(() => _retrying = false);
    }
  }

  /// Ouvre un écran de réglages du système ; un échec d'ouverture laisse l'écran tel quel.
  Future<void> _open({required bool app}) async {
    try {
      final LocationReader reader = ref.read(trackingLocationReaderProvider);
      if (app) {
        await reader.openAppSettings();
      } else {
        await reader.openLocationSettings();
      }
    } on Object {
      // Rien à faire de plus : « Réessayer la position » reste possible.
    }
  }

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final PositionProblem problem = widget.problem;
    final (String title, String text, String? hint) = switch (problem) {
      PositionProblem.notFound => (
        l10n.positionNotFoundTitle,
        l10n.positionNotFoundText,
        l10n.positionNotFoundHint,
      ),
      PositionProblem.serviceDisabled => (l10n.positionOffTitle, l10n.positionOffText, null),
      PositionProblem.denied => (l10n.positionDeniedTitle, l10n.positionDeniedText, null),
    };
    final Widget retry = ServiceButton(
      label: l10n.positionRetry,
      kind: problem == PositionProblem.notFound ? ServiceButtonKind.primary : ServiceButtonKind.secondary,
      busy: _retrying,
      onPressed: _retrying ? null : () => unawaited(_retry()),
    );
    return ServiceScaffold(
      // Texte agrandi : le corps défile au-dessus des boutons, l'indice dit qu'il y a une suite.
      scrollHint: true,
      vehicleTitle: widget.vehicleTitle,
      vehicleSubtitle: widget.vehicleSubtitle,
      body: ServiceNotice(
        icon: Icons.location_on,
        iconColor: FidjuColors.black,
        title: title,
        text: text,
        extra: hint,
      ),
      actions: <Widget>[
        if (problem == PositionProblem.serviceDisabled)
          ServiceButton(
            label: l10n.positionOpenSettings,
            onPressed: () => unawaited(_open(app: false)),
          ),
        if (problem == PositionProblem.denied)
          ServiceButton(
            label: l10n.positionOpenAppSettings,
            onPressed: () => unawaited(_open(app: true)),
          ),
        retry,
      ],
    );
  }
}
