import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../l10n/generated/app_localizations.dart';
import '../service/widgets/service_button.dart';
import '../service/widgets/service_notice.dart';
import '../service/widgets/service_scaffold.dart';
import 'tracking_providers.dart';

/// États d'exception « Position introuvable », « Localisation coupée » et « Localisation
/// non autorisée » de l'écran « Disponible » (maquette `c_gps`, L1-TRK-01, partie mobile 2).
///
/// Gabarit feuille blanche : pictogramme rond jaune, titre, texte, consigne (« Placez le
/// téléphone à découvert… » pour « introuvable », « Prévenez le gestionnaire de flotte. »
/// pour les deux autres) et un seul bouton, « Réessayer la position » (principal), pour
/// les trois variantes (choix du product owner du 9 décembre 2026, A2 et B1). Aucun bouton
/// n'ouvre les réglages du système : le téléphone est en mode kiosque, l'autorisation et la
/// localisation viennent de la gestion de flotte (MDM), et « Paramètres » n'entre jamais
/// dans la liste autorisée du kiosque.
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

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final PositionProblem problem = widget.problem;
    final (String title, String text, String hint) = switch (problem) {
      PositionProblem.notFound => (
        l10n.positionNotFoundTitle,
        l10n.positionNotFoundText,
        l10n.positionNotFoundHint,
      ),
      PositionProblem.serviceDisabled => (l10n.positionOffTitle, l10n.positionOffText, l10n.positionManagerHint),
      PositionProblem.denied => (l10n.positionDeniedTitle, l10n.positionDeniedText, l10n.positionManagerHint),
    };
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
        ServiceButton(
          label: l10n.positionRetry,
          busy: _retrying,
          onPressed: _retrying ? null : () => unawaited(_retry()),
        ),
      ],
    );
  }
}
