import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';

import '../../../l10n/generated/app_localizations.dart';
import 'service_button.dart';

/// Pastille ronde jaune clair de 72 dp portant un pictogramme (refus, attente, information).
class ServiceRoundIcon extends StatelessWidget {
  const ServiceRoundIcon({
    super.key,
    this.icon,
    this.glyph,
    this.color = FidjuColors.black,
    this.background = FidjuColors.yellowLight,
    this.border = FidjuColors.yellow,
  }) : assert(icon != null || glyph != null, 'un pictogramme est requis (icon ou glyph)');

  final IconData? icon;

  /// Pictogramme dessiné (par exemple `HourglassIcon`), à la place de `icon` : il prend
  /// la couleur de la pastille par le thème d'icône.
  final Widget? glyph;
  final Color color;

  /// Fond et contour de la pastille : jaune par défaut, vert pour une réussite.
  final Color background;
  final Color border;

  @override
  Widget build(BuildContext context) => Center(
    child: ExcludeSemantics(
      child: Container(
        width: 72,
        height: 72,
        decoration: BoxDecoration(
          color: background,
          shape: BoxShape.circle,
          border: Border.all(color: border, width: 3),
        ),
        child: glyph != null
            ? IconTheme(
                data: IconThemeData(color: color, size: 36),
                child: Center(child: glyph),
              )
            : Icon(icon, size: 36, color: color),
      ),
    ),
  );
}

/// Message centré (échec, ouverture en file, refus) : pictogramme, titre, phrase,
/// consigne et référence de trace éventuelles.
class ServiceNotice extends StatelessWidget {
  const ServiceNotice({
    super.key,
    this.icon,
    this.glyph,
    required this.iconColor,
    required this.title,
    required this.text,
    this.extra,
    this.traceId,
    this.announceText = false,
  }) : assert(icon != null || glyph != null, 'un pictogramme est requis (icon ou glyph)');

  final IconData? icon;

  /// Pictogramme dessiné à la place de `icon` (voir `ServiceRoundIcon.glyph`).
  final Widget? glyph;
  final Color iconColor;
  final String title;
  final String text;

  /// La phrase est annoncée par les lecteurs d'écran quand elle change (résultat d'un nouvel essai).
  final bool announceText;
  final String? extra;
  final String? traceId;

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final TextTheme theme = FidjuTypography.of(context);
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: <Widget>[
        ServiceRoundIcon(icon: icon, glyph: glyph, color: iconColor),
        const SizedBox(height: FidjuSpacing.md),
        Semantics(
          header: true,
          liveRegion: true,
          child: Text(title, textAlign: TextAlign.center, style: theme.headlineLarge),
        ),
        const SizedBox(height: FidjuSpacing.md),
        Semantics(
          liveRegion: announceText,
          child: Text(text, textAlign: TextAlign.center, style: theme.bodyLarge),
        ),
        if (extra != null) ...<Widget>[
          const SizedBox(height: FidjuSpacing.lg),
          ReasonLine(text: extra!),
        ],
        if (traceId != null) ...<Widget>[
          const SizedBox(height: FidjuSpacing.lg),
          Text(
            l10n.serviceTrace(traceId!),
            textAlign: TextAlign.center,
            style: theme.bodySmall!.copyWith(color: FidjuColors.gray600),
          ),
        ],
      ],
    );
  }
}

/// Indicateur d'envoi ou de lecture : arc noir sur anneau gris clair, 56 dp,
/// animé ; l'arc reste lisible à l'arrêt (capture) contrairement au jaune sur noir.
class ServiceBusy extends StatelessWidget {
  const ServiceBusy({super.key, required this.message});

  final String message;

  @override
  Widget build(BuildContext context) => Semantics(
    liveRegion: true,
    child: Column(
      mainAxisSize: MainAxisSize.min,
      children: <Widget>[
        const ExcludeSemantics(
          child: SizedBox.square(
            dimension: 56,
            child: CircularProgressIndicator(
              value: null,
              color: FidjuColors.black,
              backgroundColor: FidjuColors.gray200,
              strokeWidth: 6,
            ),
          ),
        ),
        const SizedBox(height: FidjuSpacing.lg),
        Text(message, textAlign: TextAlign.center, style: FidjuTypography.of(context).bodyLarge),
      ],
    ),
  );
}
