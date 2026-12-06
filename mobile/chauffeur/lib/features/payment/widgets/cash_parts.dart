import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';

import '../../../l10n/generated/app_localizations.dart';
import '../../ride/widgets/offline_strip.dart';

/// Pastille de statut avec son point (maquette `c_encaisser`, `c_paye`) : blanche
/// pour « Course terminée », verte pour « Payée » (charte, paiement et encaissement).
class CashPill extends StatelessWidget {
  const CashPill({super.key, required this.label, this.paid = false}) : assert(label != '');

  final String label;

  /// Pastille verte « Payée » ; sinon blanche.
  final bool paid;

  @override
  Widget build(BuildContext context) {
    final Color foreground = paid ? FidjuColors.white : FidjuColors.black;
    return Semantics(
      liveRegion: true,
      container: true,
      child: DecoratedBox(
        decoration: BoxDecoration(
          color: paid ? FidjuColors.green : FidjuColors.white,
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
              ExcludeSemantics(
                child: SizedBox.square(
                  dimension: 12,
                  child: DecoratedBox(
                    decoration: BoxDecoration(color: foreground, shape: BoxShape.circle),
                  ),
                ),
              ),
              const SizedBox(width: FidjuSpacing.sm),
              Flexible(
                child: Text(
                  label,
                  style: FidjuTypography.of(context).labelLarge!.copyWith(color: foreground),
                ),
              ),
            ],
          ),
        ),
      ),
    );
  }
}

/// Carte sombre du montant (`#262626`, comme le bandeau hors réseau) : libellé, puis
/// montant en grand, blanc sur sombre.
class CashAmountCard extends StatelessWidget {
  const CashAmountCard({super.key, required this.label, required this.amount});

  final String label;

  /// Montant déjà écrit, unité comprise (`500 FCFA`).
  final String amount;

  @override
  Widget build(BuildContext context) {
    final TextTheme theme = FidjuTypography.of(context);
    return DecoratedBox(
      decoration: BoxDecoration(
        color: RideOfflineStrip.background,
        borderRadius: BorderRadius.circular(FidjuRadii.card),
      ),
      child: Padding(
        padding: const EdgeInsets.all(FidjuSpacing.lg),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: <Widget>[
            Text(label, style: theme.bodyMedium!.copyWith(color: FidjuColors.gray200)),
            // Un grand montant (10 000 FCFA) rétrécit plutôt que de déborder.
            FittedBox(
              fit: BoxFit.scaleDown,
              alignment: AlignmentDirectional.centerStart,
              child: Text(amount, style: theme.displayLarge!.copyWith(color: FidjuColors.white)),
            ),
          ],
        ),
      ),
    );
  }
}

/// Carte verte clair « Course payée » (charte : `#E6F2E8`, titre à icône, mode,
/// montant). Sans [amount] (course trouvée déjà payée, mode et montant inconnus de
/// l'app), elle dit seulement que la course est payée : rien n'est inventé.
class CashPaidCard extends StatelessWidget {
  const CashPaidCard({super.key, required this.title, this.mode, this.amount, this.text});

  final String title;

  /// Mode de paiement (`Espèces`), si le cœur l'a rendu.
  final String? mode;

  /// Montant enregistré par le cœur, unité comprise.
  final String? amount;

  /// Phrase sous le titre.
  final String? text;

  @override
  Widget build(BuildContext context) {
    final TextTheme theme = FidjuTypography.of(context);
    return DecoratedBox(
      decoration: BoxDecoration(
        color: FidjuColors.greenLight,
        borderRadius: BorderRadius.circular(FidjuRadii.card),
      ),
      child: Padding(
        padding: const EdgeInsets.all(FidjuSpacing.lg),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: <Widget>[
            Row(
              children: <Widget>[
                const ExcludeSemantics(
                  child: Icon(Icons.check, size: 32, color: FidjuColors.green),
                ),
                const SizedBox(width: FidjuSpacing.md),
                Expanded(
                  child: Semantics(
                    header: true,
                    liveRegion: true,
                    child: Text(
                      title,
                      style: theme.titleLarge!.copyWith(
                        color: FidjuColors.black,
                        fontWeight: FontWeight.w800,
                      ),
                    ),
                  ),
                ),
              ],
            ),
            if (mode != null) ...<Widget>[
              const SizedBox(height: FidjuSpacing.sm),
              Text(mode!, style: theme.bodyMedium!.copyWith(color: FidjuColors.gray600)),
            ],
            if (amount != null)
              FittedBox(
                fit: BoxFit.scaleDown,
                alignment: AlignmentDirectional.centerStart,
                child: Text(
                  amount!,
                  style: theme.displayLarge!.copyWith(color: FidjuColors.black, fontSize: 38),
                ),
              ),
            if (text != null) ...<Widget>[
              const SizedBox(height: FidjuSpacing.sm),
              Text(text!, style: theme.bodyLarge!.copyWith(color: FidjuColors.black)),
            ],
          ],
        ),
      ),
    );
  }
}

/// Message d'état sur le panneau noir : pictogramme, titre, texte, libellé d'échec
/// de lecture, référence du support, puis consigne en dernier. Texte blanc et
/// pictogramme jaune (contrastes AA sur noir).
class CashNotice extends StatelessWidget {
  const CashNotice({
    super.key,
    required this.icon,
    required this.title,
    this.text,
    this.failure,
    this.traceId,
    this.extra,
  });

  final IconData icon;
  final String title;

  /// Phrase sous le titre ; absente quand le titre se suffit.
  final String? text;

  /// Libellé d'un échec de lecture, plus appuyé que le texte.
  final String? failure;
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
        if (text != null) ...<Widget>[
          const SizedBox(height: FidjuSpacing.md),
          Text(
            text!,
            textAlign: TextAlign.center,
            style: theme.bodyLarge!.copyWith(color: FidjuColors.white),
          ),
        ],
        if (failure != null) ...<Widget>[
          const SizedBox(height: FidjuSpacing.lg),
          Text(
            failure!,
            textAlign: TextAlign.center,
            style: theme.bodyMedium!.copyWith(color: FidjuColors.white, fontWeight: FontWeight.w600),
          ),
        ],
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

/// Indicateur de lecture : arc jaune sur anneau gris foncé, 56 dp, animé.
class CashBusy extends StatelessWidget {
  const CashBusy({super.key, required this.message});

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
