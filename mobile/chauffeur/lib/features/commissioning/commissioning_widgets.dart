import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';

import '../../l10n/generated/app_localizations.dart';
import '../service/widgets/service_scaffold.dart' show HintedScroll;

/// Police à chasse fixe de l'identifiant, de l'empreinte et de la clé (charte, gabarit « recette »).
const String commissioningMonoFamily = 'monospace';

/// Famille de repli de la chasse fixe, tant que la police du système n'est pas trouvée.
const List<String> commissioningMonoFallback = <String>['Roboto Mono', 'Courier New', 'Courier'];

TextStyle _mono(double size, {FontWeight weight = FontWeight.w400, Color color = FidjuColors.black}) => TextStyle(
  fontFamily: commissioningMonoFamily,
  fontFamilyFallback: commissioningMonoFallback,
  fontSize: size,
  fontWeight: weight,
  color: color,
  height: 1.35,
);

/// Style du champ d'identifiant (15,5 px, chasse fixe).
TextStyle commissioningFieldStyle() => _mono(15.5);

/// Pastille jaune « RECETTE » (noir sur jaune, 11,10 : 1), sur chaque écran du gabarit.
class RecettePill extends StatelessWidget {
  const RecettePill({super.key});

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    return Container(
      constraints: const BoxConstraints(minHeight: 40),
      padding: const EdgeInsets.symmetric(horizontal: FidjuSpacing.xl, vertical: FidjuSpacing.xs),
      alignment: Alignment.center,
      decoration: BoxDecoration(color: FidjuColors.yellow, borderRadius: BorderRadius.circular(FidjuRadii.button)),
      child: Text(
        l10n.commissioningPill.toUpperCase(),
        style: const TextStyle(
          fontFamily: FidjuTypography.fontFamily,
          fontFamilyFallback: FidjuTypography.fontFamilyFallback,
          fontSize: 15,
          fontWeight: FontWeight.w800,
          letterSpacing: 1.5,
          color: FidjuColors.black,
        ),
      ),
    );
  }
}

/// Bande jaune « Recette · téléphone de test » de l'écran de connexion de recette.
class RecetteBand extends StatelessWidget {
  const RecetteBand({super.key});

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    return Container(
      width: double.infinity,
      padding: const EdgeInsets.symmetric(horizontal: FidjuSpacing.md, vertical: FidjuSpacing.sm),
      decoration: BoxDecoration(color: FidjuColors.yellow, borderRadius: BorderRadius.circular(FidjuRadii.small)),
      child: Text(
        l10n.commissioningBand.toUpperCase(),
        textAlign: TextAlign.center,
        style: FidjuTypography.of(context).labelMedium!.copyWith(fontWeight: FontWeight.w800, letterSpacing: 0.5),
      ),
    );
  }
}

/// Gabarit « recette » : partie haute noire d'une ligne (logo, pastille), feuille blanche qui
/// défile, actions fixées en bas.
class RecetteScaffold extends StatelessWidget {
  const RecetteScaffold({super.key, required this.body, required this.actions});

  final Widget body;

  /// Raison ou condition, puis boutons, empilés au pied de la feuille.
  final List<Widget> actions;

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    return Scaffold(
      backgroundColor: FidjuColors.black,
      body: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: <Widget>[
          SafeArea(
            bottom: false,
            child: Padding(
              padding: const EdgeInsets.fromLTRB(FidjuSpacing.lg, FidjuSpacing.md, FidjuSpacing.lg, FidjuSpacing.lg),
              child: Row(
                mainAxisAlignment: MainAxisAlignment.spaceBetween,
                children: <Widget>[
                  FidjuLogo(semanticLabel: l10n.logoLabel, width: 120),
                  const SizedBox(width: FidjuSpacing.md),
                  // La pastille rétrécit plutôt que de déborder quand le texte est très agrandi.
                  const Flexible(
                    child: FittedBox(fit: BoxFit.scaleDown, alignment: Alignment.centerRight, child: RecettePill()),
                  ),
                ],
              ),
            ),
          ),
          Expanded(
            child: DecoratedBox(
              decoration: const BoxDecoration(
                color: FidjuColors.white,
                borderRadius: BorderRadius.vertical(top: Radius.circular(FidjuRadii.dialog)),
              ),
              child: SafeArea(
                top: false,
                child: LayoutBuilder(
                  builder: (BuildContext context, BoxConstraints constraints) => Column(
                    crossAxisAlignment: CrossAxisAlignment.stretch,
                    children: <Widget>[
                      // Un messager et un échafaudage propres à la zone défilante : un message passager
                      // (« Clé publique copiée. ») se pose au pied de cette zone, au-dessus des actions
                      // fixes, et ne recouvre pas « Aller à la connexion ».
                      Expanded(
                        child: ScaffoldMessenger(
                          child: Scaffold(
                            backgroundColor: Colors.transparent,
                            body: HintedScroll(
                              hint: true,
                              background: FidjuColors.white,
                              padding: const EdgeInsets.fromLTRB(
                                FidjuSpacing.lg,
                                FidjuSpacing.xl,
                                FidjuSpacing.lg,
                                FidjuSpacing.sm,
                              ),
                              child: body,
                            ),
                          ),
                        ),
                      ),
                      // Les actions ne prennent jamais plus de 55 % de la feuille : au-delà elles défilent.
                      ConstrainedBox(
                        constraints: BoxConstraints(maxHeight: constraints.maxHeight * 0.55),
                        child: SingleChildScrollView(
                          padding: const EdgeInsets.fromLTRB(
                            FidjuSpacing.lg,
                            FidjuSpacing.sm,
                            FidjuSpacing.lg,
                            FidjuSpacing.lg,
                          ),
                          child: Column(
                            crossAxisAlignment: CrossAxisAlignment.stretch,
                            children: <Widget>[
                              for (int i = 0; i < actions.length; i++) ...<Widget>[
                                if (i > 0) const SizedBox(height: FidjuSpacing.sm),
                                actions[i],
                              ],
                            ],
                          ),
                        ),
                      ),
                    ],
                  ),
                ),
              ),
            ),
          ),
        ],
      ),
    );
  }
}

/// Titre de l'écran (26 px, 800), annoncé comme titre.
class RecetteTitle extends StatelessWidget {
  const RecetteTitle(this.text, {super.key, this.icon, this.iconColor, this.color});

  final String text;
  final IconData? icon;
  final Color? iconColor;
  final Color? color;

  @override
  Widget build(BuildContext context) {
    final TextStyle style = FidjuTypography.of(context).headlineLarge!.copyWith(color: color);
    return Semantics(
      header: true,
      child: Row(
        children: <Widget>[
          if (icon != null) ...<Widget>[
            ExcludeSemantics(child: Icon(icon, size: 28, color: iconColor ?? color)),
            const SizedBox(width: FidjuSpacing.sm),
          ],
          Expanded(child: Text(text, style: style)),
        ],
      ),
    );
  }
}

/// Ligne de raison ou de condition au-dessus du bouton principal : pictogramme décoratif
/// (le texte est le libellé), 15 px, 600.
class RecetteReason extends StatelessWidget {
  const RecetteReason({super.key, required this.icon, required this.text});

  final IconData icon;
  final String text;

  @override
  Widget build(BuildContext context) => Padding(
    padding: const EdgeInsets.only(bottom: FidjuSpacing.sm),
    child: Semantics(
      liveRegion: true,
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: <Widget>[
          ExcludeSemantics(child: Icon(icon, size: 24, color: FidjuColors.black)),
          const SizedBox(width: FidjuSpacing.md),
          Expanded(
            child: Text(
              text,
              style: FidjuTypography.of(context).bodyMedium!.copyWith(fontWeight: FontWeight.w600),
            ),
          ),
        ],
      ),
    ),
  );
}

/// Bouton principal inactif, sans la raison sous le bouton de `FidjuButton` : la maquette met
/// la raison au-dessus, dans [RecetteReason].
class RecetteInactiveButton extends StatelessWidget {
  const RecetteInactiveButton({super.key, required this.label});

  final String label;

  @override
  Widget build(BuildContext context) => Semantics(
    button: true,
    enabled: false,
    label: label,
    child: ExcludeSemantics(
      child: Container(
        constraints: BoxConstraints(minHeight: FidjuMetrics.buttonHeight(context)),
        padding: const EdgeInsets.symmetric(horizontal: FidjuSpacing.xl, vertical: FidjuSpacing.md),
        alignment: Alignment.center,
        decoration: BoxDecoration(
          color: FidjuColors.gray200,
          borderRadius: BorderRadius.circular(FidjuRadii.button),
        ),
        child: Text(
          label,
          textAlign: TextAlign.center,
          style: FidjuTypography.of(context).labelLarge!.copyWith(color: FidjuColors.gray600),
        ),
      ),
    ),
  );
}

/// Message d'avertissement (charte, section 5) : fond jaune clair, filet jaune, texte noir,
/// pictogramme d'alerte, titre optionnel. Jamais de rouge.
class RecetteWarning extends StatelessWidget {
  const RecetteWarning({super.key, this.title, required this.text});

  final String? title;
  final String text;

  @override
  Widget build(BuildContext context) {
    final TextTheme theme = FidjuTypography.of(context);
    return Semantics(
      liveRegion: true,
      container: true,
      child: DecoratedBox(
        decoration: BoxDecoration(
          color: FidjuColors.yellowLight,
          border: Border.all(color: FidjuColors.yellow, width: 2),
          borderRadius: BorderRadius.circular(FidjuRadii.card),
        ),
        child: Padding(
          padding: const EdgeInsets.all(FidjuSpacing.md),
          child: Row(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: <Widget>[
              const ExcludeSemantics(child: Icon(Icons.warning_amber_rounded, size: 28, color: FidjuColors.black)),
              const SizedBox(width: FidjuSpacing.md),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: <Widget>[
                    if (title != null) Text(title!, style: theme.bodyLarge!.copyWith(fontWeight: FontWeight.w800)),
                    Text(text, style: theme.bodyLarge!.copyWith(fontWeight: FontWeight.w500)),
                  ],
                ),
              ),
            ],
          ),
        ),
      ),
    );
  }
}

/// Carte de la clé : fond `#F4F5F0`, filet `#E2E4DB`, coins de 16 px, libellé précédé d'un pictogramme.
class RecetteCard extends StatelessWidget {
  const RecetteCard({super.key, required this.icon, required this.label, required this.children});

  final IconData icon;
  final String label;
  final List<Widget> children;

  @override
  Widget build(BuildContext context) => Container(
    width: double.infinity,
    padding: const EdgeInsets.all(FidjuSpacing.md),
    decoration: BoxDecoration(
      color: FidjuColors.gray50,
      border: Border.all(color: FidjuColors.gray200, width: 1.5),
      borderRadius: BorderRadius.circular(FidjuRadii.field),
    ),
    child: Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: <Widget>[
        Semantics(
          header: true,
          child: Row(
            children: <Widget>[
              ExcludeSemantics(child: Icon(icon, size: 22, color: FidjuColors.black)),
              const SizedBox(width: FidjuSpacing.sm),
              Expanded(
                child: Text(
                  label,
                  style: FidjuTypography.of(context).bodyLarge!.copyWith(fontWeight: FontWeight.w700, fontSize: 14.5),
                ),
              ),
            ],
          ),
        ),
        const SizedBox(height: FidjuSpacing.xs),
        ...children,
      ],
    ),
  );
}

/// Légende d'une carte : 14 px au moins.
class RecetteCaption extends StatelessWidget {
  const RecetteCaption(this.text, {super.key});

  final String text;

  @override
  Widget build(BuildContext context) => Padding(
    padding: const EdgeInsets.only(top: FidjuSpacing.xs),
    child: Text(text, style: FidjuTypography.of(context).bodySmall!.copyWith(fontWeight: FontWeight.w500)),
  );
}

/// Identifiant du client : préfixe `fidju-tablette-` en gris, UUID en gras (la partie que
/// le script demande). Chasse fixe de 14 px.
class ClientIdText extends StatelessWidget {
  const ClientIdText(this.clientId, {super.key});

  final String clientId;

  static const String _prefix = 'fidju-tablette-';

  @override
  Widget build(BuildContext context) {
    final bool prefixed = clientId.startsWith(_prefix);
    return Text.rich(
      TextSpan(
        children: <InlineSpan>[
          if (prefixed) TextSpan(text: _prefix, style: _mono(14, color: FidjuColors.gray600)),
          TextSpan(
            text: prefixed ? clientId.substring(_prefix.length) : clientId,
            style: _mono(14, weight: FontWeight.w800),
          ),
        ],
      ),
    );
  }
}

/// Empreinte de 64 caractères hexadécimaux, en 8 groupes de 8, deux groupes par ligne
/// (chasse fixe de 17 px, 800). Le lecteur d'écran lit les groupes, un à un, tels qu'affichés.
class FingerprintText extends StatelessWidget {
  const FingerprintText(this.fingerprint, {super.key});

  final String fingerprint;

  /// Les huit groupes de huit caractères.
  static List<String> groups(String fingerprint) => <String>[
    for (int i = 0; i + 8 <= fingerprint.length; i += 8) fingerprint.substring(i, i + 8),
  ];

  @override
  Widget build(BuildContext context) {
    final List<String> g = groups(fingerprint);
    return Semantics(
      container: true,
      label: g.join(' '),
      child: ExcludeSemantics(
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: <Widget>[
            for (int i = 0; i + 1 < g.length; i += 2) Text('${g[i]} ${g[i + 1]}', style: _mono(17, weight: FontWeight.w800)),
          ],
        ),
      ),
    );
  }
}

/// Clé publique au format PEM : chasse fixe de 12 px sur fond blanc (texte à copier, jamais à
/// lire : exception écrite de la charte au minimum de 14 px).
class PemBox extends StatelessWidget {
  const PemBox(this.pem, {super.key});

  final String pem;

  @override
  Widget build(BuildContext context) => Container(
    width: double.infinity,
    margin: const EdgeInsets.symmetric(vertical: FidjuSpacing.sm),
    padding: const EdgeInsets.all(FidjuSpacing.sm),
    decoration: BoxDecoration(
      color: FidjuColors.white,
      border: Border.all(color: FidjuColors.gray200, width: 1.5),
      borderRadius: BorderRadius.circular(FidjuRadii.small),
    ),
    child: Text(pem.trimRight(), style: _mono(12)),
  );
}

/// Forme attendue de l'identifiant : libellé puis chasse fixe, sur fond gris clair.
class ExpectedFormat extends StatelessWidget {
  const ExpectedFormat({super.key});

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: <Widget>[
        Text(l10n.commissioningExpectedFormatLabel, style: FidjuTypography.of(context).labelMedium),
        const SizedBox(height: FidjuSpacing.xs),
        Container(
          width: double.infinity,
          padding: const EdgeInsets.all(FidjuSpacing.sm),
          decoration: BoxDecoration(
            color: FidjuColors.gray50,
            borderRadius: BorderRadius.circular(FidjuRadii.small),
          ),
          child: Text(l10n.commissioningExpectedFormat, style: _mono(14, color: FidjuColors.gray600)),
        ),
      ],
    );
  }
}
