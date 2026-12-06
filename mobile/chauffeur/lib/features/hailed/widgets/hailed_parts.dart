import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';

import '../../../l10n/generated/app_localizations.dart';
import '../../ride/widgets/offline_strip.dart';

/// Hauteur des actions secondaires et des lignes de repères (charte : 64 dp).
const double hailedSecondaryHeight = 64;

/// Fond des cartes sombres du panneau (`#262626`, comme le bandeau hors réseau).
const Color hailedCardColor = RideOfflineStrip.background;

/// Filet des lignes de repères : `#6F7268`, 3,7 contre le noir (charte, choix d'un
/// repère).
const Color hailedRowBorder = Color(0xFF6F7268);

/// Pastille du statut, jaune à point noir (maquette).
class HailedPill extends StatelessWidget {
  const HailedPill({super.key, required this.label});

  final String label;

  @override
  Widget build(BuildContext context) => Align(
    alignment: AlignmentDirectional.centerStart,
    child: Semantics(
      liveRegion: true,
      container: true,
      child: DecoratedBox(
        decoration: BoxDecoration(
          color: FidjuColors.yellow,
          borderRadius: BorderRadius.circular(FidjuRadii.dialog * 2),
        ),
        child: Padding(
          padding: const EdgeInsets.symmetric(
            horizontal: FidjuSpacing.lg,
            vertical: FidjuSpacing.sm,
          ),
          child: Row(
            mainAxisSize: MainAxisSize.min,
            children: <Widget>[
              const ExcludeSemantics(
                child: SizedBox.square(
                  dimension: 12,
                  child: DecoratedBox(
                    decoration: BoxDecoration(color: FidjuColors.black, shape: BoxShape.circle),
                  ),
                ),
              ),
              const SizedBox(width: FidjuSpacing.sm),
              Flexible(
                child: Text(
                  label,
                  style: FidjuTypography.of(context).labelLarge!.copyWith(color: FidjuColors.black),
                ),
              ),
            ],
          ),
        ),
      ),
    ),
  );
}

/// Carte sombre du panneau.
class HailedCard extends StatelessWidget {
  const HailedCard({super.key, required this.children});

  final List<Widget> children;

  @override
  Widget build(BuildContext context) => DecoratedBox(
    decoration: BoxDecoration(
      color: hailedCardColor,
      borderRadius: BorderRadius.circular(FidjuRadii.card),
    ),
    child: Padding(
      padding: const EdgeInsets.all(FidjuSpacing.lg),
      child: Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: children),
    ),
  );
}

/// Libellé en petit, puis valeur en grand, sur une carte sombre.
class HailedValueCard extends StatelessWidget {
  const HailedValueCard({super.key, required this.title, required this.value, this.caption});

  final String title;
  final String value;

  /// Ligne sous la valeur (état de l'envoi, légende).
  final String? caption;

  @override
  Widget build(BuildContext context) {
    final TextTheme theme = FidjuTypography.of(context);
    return HailedCard(
      children: <Widget>[
        Text(title, style: theme.bodySmall!.copyWith(color: FidjuColors.gray200)),
        const SizedBox(height: FidjuSpacing.xs),
        Text(value, style: theme.headlineLarge!.copyWith(color: FidjuColors.white)),
        if (caption != null) ...<Widget>[
          const SizedBox(height: FidjuSpacing.xs),
          Text(
            caption!,
            style: theme.bodyMedium!.copyWith(color: FidjuColors.gray200, fontWeight: FontWeight.w600),
          ),
        ],
      ],
    );
  }
}

/// Montant dû ou mode de paiement : libellé, valeur, légende.
class HailedTile extends StatelessWidget {
  const HailedTile({super.key, required this.label, required this.value, this.caption});

  final String label;
  final String value;
  final String? caption;

  @override
  Widget build(BuildContext context) {
    final TextTheme theme = FidjuTypography.of(context);
    return DecoratedBox(
      decoration: BoxDecoration(
        color: hailedCardColor,
        borderRadius: BorderRadius.circular(FidjuRadii.card),
      ),
      child: Padding(
        padding: const EdgeInsets.all(FidjuSpacing.lg),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: <Widget>[
            Text(label, style: theme.bodyMedium!.copyWith(color: FidjuColors.gray200)),
            Text(value, style: theme.headlineLarge!.copyWith(color: FidjuColors.white)),
            if (caption != null)
              Text(caption!, style: theme.bodyMedium!.copyWith(color: FidjuColors.gray200)),
          ],
        ),
      ),
    );
  }
}

/// Ligne de confirmation (coche verte sur carte sombre) ou d'avertissement (point
/// d'exclamation jaune).
class HailedMessage extends StatelessWidget {
  const HailedMessage({super.key, required this.text, this.ok = false, this.title});

  final String text;
  final String? title;

  /// Vrai : coche de validation ; sinon, pictogramme d'attention.
  final bool ok;

  @override
  Widget build(BuildContext context) {
    final TextTheme theme = FidjuTypography.of(context);
    return Semantics(
      liveRegion: true,
      container: true,
      child: HailedCard(
        children: <Widget>[
          Row(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: <Widget>[
              ExcludeSemantics(
                child: Icon(
                  ok ? Icons.check_circle_outline : Icons.error_outline,
                  size: 24,
                  color: ok ? FidjuColors.white : FidjuColors.yellow,
                ),
              ),
              const SizedBox(width: FidjuSpacing.md),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: <Widget>[
                    if (title != null)
                      Text(
                        title!,
                        style: theme.bodyLarge!.copyWith(
                          color: FidjuColors.white,
                          fontWeight: FontWeight.w800,
                        ),
                      ),
                    Text(text, style: theme.bodyLarge!.copyWith(color: FidjuColors.white)),
                  ],
                ),
              ),
            ],
          ),
        ],
      ),
    );
  }
}

/// Message d'état sur le panneau noir : pictogramme jaune, titre, texte, référence
/// du support, puis consigne en dernier.
class HailedNotice extends StatelessWidget {
  const HailedNotice({
    super.key,
    required this.icon,
    required this.title,
    required this.text,
    this.traceId,
    this.extra,
  });

  final IconData icon;
  final String title;
  final String text;
  final String? traceId;

  /// Consigne, toujours en dernier.
  final String? extra;

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final TextTheme theme = FidjuTypography.of(context);
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: <Widget>[
        ExcludeSemantics(child: Icon(icon, size: 48, color: FidjuColors.yellow)),
        const SizedBox(height: FidjuSpacing.md),
        Semantics(
          header: true,
          liveRegion: true,
          child: Text(
            title,
            textAlign: TextAlign.center,
            style: theme.headlineLarge!.copyWith(color: FidjuColors.white),
          ),
        ),
        const SizedBox(height: FidjuSpacing.md),
        Text(
          text,
          textAlign: TextAlign.center,
          style: theme.bodyLarge!.copyWith(color: FidjuColors.white),
        ),
        if (traceId != null) ...<Widget>[
          const SizedBox(height: FidjuSpacing.lg),
          Text(
            l10n.rideTrace(traceId!),
            textAlign: TextAlign.center,
            style: theme.bodySmall!.copyWith(color: FidjuColors.gray200),
          ),
        ],
        if (extra != null) ...<Widget>[
          const SizedBox(height: FidjuSpacing.lg),
          Text(
            extra!,
            textAlign: TextAlign.center,
            style: theme.bodyMedium!.copyWith(color: FidjuColors.gray200, fontWeight: FontWeight.w600),
          ),
        ],
      ],
    );
  }
}

/// Indicateur d'attente : arc jaune sur anneau gris foncé, 56 dp, animé.
class HailedBusy extends StatelessWidget {
  const HailedBusy({super.key, required this.message});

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
              color: FidjuColors.yellow,
              backgroundColor: FidjuColors.gray600,
              strokeWidth: 6,
            ),
          ),
        ),
        const SizedBox(height: FidjuSpacing.lg),
        Text(
          message,
          textAlign: TextAlign.center,
          style: FidjuTypography.of(context).bodyLarge!.copyWith(color: FidjuColors.white),
        ),
      ],
    ),
  );
}

/// Action secondaire du panneau noir : contour blanc, 64 dp (charte). Jamais jaune :
/// le geste principal reste le premier bouton.
class HailedOutlineButton extends StatelessWidget {
  const HailedOutlineButton({super.key, required this.label, required this.onPressed, this.icon})
    : assert(label != '');

  final String label;

  /// `null` : bouton inactif.
  final VoidCallback? onPressed;
  final IconData? icon;

  @override
  Widget build(BuildContext context) {
    final bool disabled = onPressed == null;
    final Color color = disabled ? FidjuColors.gray600 : FidjuColors.white;
    final TextStyle textStyle = FidjuTypography.of(context).labelLarge!.copyWith(color: color);
    return TextButton(
      onPressed: onPressed,
      style: ButtonStyle(
        minimumSize: const WidgetStatePropertyAll(Size(double.infinity, hailedSecondaryHeight)),
        padding: const WidgetStatePropertyAll(
          EdgeInsets.symmetric(horizontal: FidjuSpacing.xl, vertical: FidjuSpacing.md),
        ),
        foregroundColor: WidgetStatePropertyAll(color),
        textStyle: WidgetStatePropertyAll(textStyle),
        side: WidgetStatePropertyAll(BorderSide(color: color, width: 2)),
        shape: WidgetStatePropertyAll(
          RoundedRectangleBorder(borderRadius: BorderRadius.circular(FidjuRadii.button)),
        ),
      ),
      // Libellé aligné au début quand une icône le précède : l'icône reste collée à
      // son texte, même quand il passe sur deux lignes.
      child: Row(
        mainAxisSize: MainAxisSize.min,
        mainAxisAlignment: MainAxisAlignment.center,
        children: <Widget>[
          if (icon != null) ...<Widget>[
            ExcludeSemantics(child: Icon(icon, size: 24)),
            const SizedBox(width: FidjuSpacing.sm),
          ],
          Flexible(
            child: Text(
              label,
              textAlign: icon != null ? TextAlign.start : TextAlign.center,
              style: textStyle,
            ),
          ),
        ],
      ),
    );
  }
}

/// Ligne de repère de 64 dp au moins sur `#262626`, cerclée de `#6F7268` : pictogramme
/// et nom (quartier en dessous quand il existe). Le choix est l'action.
class HailedLandmarkRow extends StatelessWidget {
  const HailedLandmarkRow({
    super.key,
    required this.name,
    required this.semanticLabel,
    required this.onPressed,
    this.neighborhood,
  });

  final String name;
  final String? neighborhood;
  final String semanticLabel;
  final VoidCallback onPressed;

  @override
  Widget build(BuildContext context) {
    final TextTheme theme = FidjuTypography.of(context);
    return Semantics(
      button: true,
      label: semanticLabel,
      excludeSemantics: true,
      onTap: onPressed,
      child: Material(
        color: hailedCardColor,
        shape: RoundedRectangleBorder(
          borderRadius: BorderRadius.circular(FidjuRadii.card),
          side: const BorderSide(color: hailedRowBorder, width: 2),
        ),
        child: InkWell(
          onTap: onPressed,
          borderRadius: BorderRadius.circular(FidjuRadii.card),
          child: ConstrainedBox(
            constraints: const BoxConstraints(minHeight: hailedSecondaryHeight),
            child: Padding(
              padding: const EdgeInsets.symmetric(
                horizontal: FidjuSpacing.lg,
                vertical: FidjuSpacing.md,
              ),
              child: Row(
                children: <Widget>[
                  const ExcludeSemantics(
                    child: Icon(Icons.place_outlined, color: FidjuColors.yellow, size: 24),
                  ),
                  const SizedBox(width: FidjuSpacing.md),
                  Expanded(
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: <Widget>[
                        Text(
                          name,
                          style: theme.bodyLarge!.copyWith(
                            color: FidjuColors.white,
                            fontWeight: FontWeight.w700,
                          ),
                        ),
                        if (neighborhood != null)
                          Text(
                            neighborhood!,
                            style: theme.bodyMedium!.copyWith(color: FidjuColors.gray200),
                          ),
                      ],
                    ),
                  ),
                ],
              ),
            ),
          ),
        ),
      ),
    );
  }
}
