import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';

import '../../../l10n/generated/app_localizations.dart';
import '../service_format.dart';

/// Relevé saisi, en grand : chiffres séparés par milliers et unité, ou le texte
/// d'aide tant que rien n'est saisi. Cerclé de rouge en cas d'erreur (le message
/// est écrit sous le champ, la couleur n'est jamais seule).
class OdometerDisplay extends StatelessWidget {
  const OdometerDisplay({super.key, required this.km, this.hasError = false, this.compact = false});

  /// Relevé saisi, `null` si rien n'est saisi.
  final int? km;
  final bool hasError;

  /// Affichage resserré (chiffres de 36 px, marges réduites) : libère la place du
  /// message d'erreur pour que le pavé tienne sans défiler.
  final bool compact;

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final TextTheme text = FidjuTypography.of(context);
    final int? value = km;
    return Semantics(
      liveRegion: true,
      label: value == null ? l10n.serviceOdometerPlaceholder : l10n.serviceOdometerValue(formatKmWithUnit(value)),
      excludeSemantics: true,
      child: Container(
        constraints: BoxConstraints(minHeight: compact ? 0 : 88),
        alignment: Alignment.center,
        padding: EdgeInsets.symmetric(
          horizontal: FidjuSpacing.lg,
          vertical: compact ? FidjuSpacing.xs + 2 : FidjuSpacing.md,
        ),
        decoration: BoxDecoration(
          color: FidjuColors.gray50,
          borderRadius: BorderRadius.circular(FidjuRadii.field),
          border: Border.all(
            color: hasError ? FidjuColors.red : FidjuColors.gray200,
            width: hasError ? 3 : 2,
          ),
        ),
        child: value == null
            ? Text(
                l10n.serviceOdometerPlaceholder,
                textAlign: TextAlign.center,
                style: text.bodyLarge!.copyWith(color: FidjuColors.gray600),
              )
            : Row(
                mainAxisSize: MainAxisSize.min,
                children: <Widget>[
                  Flexible(
                    child: FittedBox(
                      fit: BoxFit.scaleDown,
                      child: Text(
                        formatKm(value),
                        style: compact ? text.displayLarge!.copyWith(fontSize: 36) : text.displayLarge,
                      ),
                    ),
                  ),
                  const SizedBox(width: FidjuSpacing.sm),
                  Text(
                    l10n.serviceOdometerUnit,
                    style: text.labelLarge!.copyWith(color: FidjuColors.gray600),
                  ),
                ],
              ),
      ),
    );
  }
}

/// Pavé numérique à grosses touches (64 dp de haut, 8 dp entre deux touches) :
/// les chiffres de 1 à 9, puis 0 et « Effacer ». [compact] ramène les touches à
/// 56 dp quand un message d'erreur occupe la place (le pavé reste sans défilement).
class OdometerKeypad extends StatelessWidget {
  const OdometerKeypad({super.key, required this.onDigit, required this.onErase, this.compact = false});

  final ValueChanged<String> onDigit;
  final VoidCallback onErase;
  final bool compact;

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    // Compact : 6 dp entre deux rangées et rien sous la dernière (la place du message).
    Widget row(List<Widget> keys, {bool last = false}) => Padding(
      padding: EdgeInsets.only(bottom: compact ? (last ? 0 : 6) : FidjuSpacing.sm),
      child: Row(
        children: <Widget>[
          for (int i = 0; i < keys.length; i++) ...<Widget>[
            if (i > 0) const SizedBox(width: FidjuSpacing.sm),
            Expanded(child: keys[i]),
          ],
        ],
      ),
    );
    Widget digit(String d) => _Key(
      key: ValueKey<String>('touche-$d'),
      label: d,
      semanticLabel: d,
      compact: compact,
      onPressed: () => onDigit(d),
    );
    return Column(
      children: <Widget>[
        row(<Widget>[digit('1'), digit('2'), digit('3')]),
        row(<Widget>[digit('4'), digit('5'), digit('6')]),
        row(<Widget>[digit('7'), digit('8'), digit('9')]),
        row(<Widget>[
          const SizedBox.shrink(),
          digit('0'),
          _Key(
            key: const ValueKey<String>('touche-effacer'),
            label: l10n.serviceOdometerErase,
            semanticLabel: l10n.serviceOdometerErase,
            icon: Icons.backspace_outlined,
            compact: compact,
            onPressed: onErase,
          ),
        ], last: true),
      ],
    );
  }
}

class _Key extends StatelessWidget {
  const _Key({
    super.key,
    required this.label,
    required this.semanticLabel,
    required this.onPressed,
    this.icon,
    this.compact = false,
  });

  final String label;
  final String semanticLabel;
  final VoidCallback onPressed;
  final IconData? icon;
  final bool compact;

  @override
  Widget build(BuildContext context) {
    final TextTheme text = FidjuTypography.of(context);
    final bool isDigit = icon == null;
    return Semantics(
      button: true,
      label: semanticLabel,
      excludeSemantics: true,
      onTap: onPressed,
      child: Material(
        color: FidjuColors.gray50,
        shape: RoundedRectangleBorder(
          borderRadius: BorderRadius.circular(FidjuRadii.card),
          side: const BorderSide(color: FidjuColors.gray200, width: 2),
        ),
        child: InkWell(
          customBorder: RoundedRectangleBorder(borderRadius: BorderRadius.circular(FidjuRadii.card)),
          onTap: onPressed,
          child: ConstrainedBox(
            constraints: BoxConstraints(minHeight: compact ? 56 : FidjuMetrics.touchTarget(context)),
            child: Center(
              child: Row(
                mainAxisSize: MainAxisSize.min,
                children: <Widget>[
                  if (icon != null) ...<Widget>[
                    Icon(icon, size: 22),
                    const SizedBox(width: FidjuSpacing.xs),
                  ],
                  Flexible(
                    child: Text(
                      label,
                      style: isDigit
                          ? text.displayLarge!.copyWith(fontSize: 30)
                          : text.labelMedium!.copyWith(fontSize: 15, fontWeight: FontWeight.w700),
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
