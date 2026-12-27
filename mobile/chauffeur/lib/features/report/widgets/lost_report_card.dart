import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../l10n/generated/app_localizations.dart';
import '../../offer/offer_host.dart' show offerNoticeDuration;
import '../../offer/widgets/offer_outcome_notice.dart';
import '../lost_report.dart';
import '../report_screen.dart';
import '../report_state.dart';

/// Avis « à reprendre » de l'écran « Disponible » : signalement non envoyé, non confirmé ou
/// refusé parce qu'une course a fermé l'écran de saisie (L1-SAF-02, proposition 66 du
/// design, charte `.chf-retour`). Carte jaune clair à filet jaune, sans rouge ; boutons à
/// contour noir de 64 dp, jamais jaunes. Sans délai : il reste jusqu'à un de ses boutons.
///
/// À poser seulement quand aucun message de 8 secondes n'est à l'écran : jamais deux boutons
/// de signalement en même temps.
class LostReportCard extends ConsumerWidget {
  const LostReportCard({super.key, required this.lost});

  final LostReport lost;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    if (lost.kind == LostReportKind.saved) return const _SavedNotice();
    final AppLocalizations l10n = AppLocalizations.of(context);
    final TextTheme text = FidjuTypography.of(context);
    final (String title, String sentence) = switch (lost.kind) {
      LostReportKind.unconfirmed => (l10n.lostReportUnconfirmedTitle, l10n.lostReportUnconfirmedText),
      LostReportKind.refused => (l10n.lostReportRefusedTitle, l10n.lostReportRefusedText),
      LostReportKind.notSent || LostReportKind.saved => (
        l10n.lostReportNotSentTitle,
        l10n.lostReportNotSentText,
      ),
    };
    final TextStyle base = text.bodyMedium!.copyWith(color: FidjuColors.black);
    final LostReportNotifier notifier = ref.read(lostReportProvider.notifier);
    return Padding(
      padding: const EdgeInsets.only(bottom: FidjuSpacing.sm),
      child: Semantics(
        key: const ValueKey<String>('avis-signalement-sans-suite'),
        container: true,
        liveRegion: true,
        explicitChildNodes: true,
        child: ClipRRect(
          borderRadius: BorderRadius.circular(FidjuRadii.card),
          child: DecoratedBox(
            decoration: const BoxDecoration(
              color: FidjuColors.yellowLight,
              border: Border(left: BorderSide(color: FidjuColors.yellow, width: 5)),
            ),
            child: Padding(
              padding: const EdgeInsets.all(FidjuSpacing.smPlus),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: <Widget>[
                  Row(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: <Widget>[
                      const ExcludeSemantics(
                        child: Icon(Icons.info_outline, color: FidjuColors.black, size: 26),
                      ),
                      const SizedBox(width: FidjuSpacing.md),
                      Expanded(
                        child: Column(
                          crossAxisAlignment: CrossAxisAlignment.start,
                          children: <Widget>[
                            Semantics(
                              header: true,
                              child: Text(
                                title,
                                style: base.copyWith(
                                  fontSize: 20,
                                  fontWeight: FontWeight.w800,
                                  height: 1.2,
                                ),
                              ),
                            ),
                            const SizedBox(height: 2),
                            Text(
                              sentence,
                              style: base.copyWith(
                                fontSize: 16,
                                fontWeight: FontWeight.w500,
                                height: 1.3,
                              ),
                            ),
                            const SizedBox(height: FidjuSpacing.xs),
                            Text(
                              _rideLine(l10n),
                              style: base.copyWith(
                                fontSize: 15,
                                fontWeight: FontWeight.w700,
                                height: 1.3,
                              ),
                            ),
                          ],
                        ),
                      ),
                    ],
                  ),
                  const SizedBox(height: FidjuSpacing.sm),
                  if (lost.canRetake) ...<Widget>[
                    LostReportButton(
                      label: l10n.lostReportRetake,
                      onPressed: () => unawaited(
                        openReportScreen(
                          context,
                          rideId: lost.rideId,
                          origin: lost.origin,
                          pickupLabel: lost.pickupLabel,
                          fromNotice: true,
                        ),
                      ),
                    ),
                    const SizedBox(height: FidjuSpacing.sm),
                    LostReportButton(
                      label: l10n.lostReportDismiss,
                      onPressed: notifier.clear,
                    ),
                  ] else
                    LostReportButton(
                      label: l10n.lostReportUnderstood,
                      onPressed: notifier.clear,
                    ),
                ],
              ),
            ),
          ),
        ),
      ),
    );
  }

  /// Statut d'origine et repère de prise en charge ; le statut seul sans repère connu.
  String _rideLine(AppLocalizations l10n) {
    final String? place = lost.pickupLabel;
    return switch (lost.origin) {
      ReportOrigin.cancelled =>
        place == null ? l10n.lostReportRideCancelled : l10n.lostReportRideCancelledAt(place),
      ReportOrigin.paid =>
        place == null ? l10n.lostReportRidePaid : l10n.lostReportRidePaidAt(place),
    };
  }
}

/// Bouton de l'avis (charte `.btn-contour-noir`) : fond blanc, contour noir, 64 dp au moins,
/// jamais jaune. Texte à 18 px : « Refaire le signalement » tient sur une ligne à 130 %.
class LostReportButton extends StatelessWidget {
  const LostReportButton({super.key, required this.label, required this.onPressed});

  /// Hauteur des boutons de l'avis (ADR 0058).
  static const double height = 64;

  final String label;
  final VoidCallback onPressed;

  @override
  Widget build(BuildContext context) {
    final TextStyle style = FidjuTypography.of(
      context,
    ).labelLarge!.copyWith(color: FidjuColors.black, fontSize: 18);
    return TextButton(
      onPressed: onPressed,
      style: ButtonStyle(
        minimumSize: const WidgetStatePropertyAll<Size>(Size(double.infinity, height)),
        padding: const WidgetStatePropertyAll<EdgeInsetsGeometry>(
          EdgeInsets.symmetric(horizontal: FidjuSpacing.sm, vertical: FidjuSpacing.sm),
        ),
        backgroundColor: const WidgetStatePropertyAll<Color>(FidjuColors.white),
        foregroundColor: const WidgetStatePropertyAll<Color>(FidjuColors.black),
        textStyle: WidgetStatePropertyAll<TextStyle>(style),
        side: const WidgetStatePropertyAll<BorderSide>(
          BorderSide(color: FidjuColors.black, width: 2),
        ),
        shape: WidgetStatePropertyAll<OutlinedBorder>(
          RoundedRectangleBorder(borderRadius: BorderRadius.circular(FidjuRadii.button)),
        ),
      ),
      child: Text(label, textAlign: TextAlign.center, style: style),
    );
  }
}

/// « Signalement enregistré. FIDJU l'a reçu. » au retour sur « Disponible », le temps des
/// autres messages de cet écran ([offerNoticeDuration], aucun délai nouveau).
class _SavedNotice extends ConsumerStatefulWidget {
  const _SavedNotice();

  @override
  ConsumerState<_SavedNotice> createState() => _SavedNoticeState();
}

class _SavedNoticeState extends ConsumerState<_SavedNotice> {
  late final Timer _timer;

  @override
  void initState() {
    super.initState();
    _timer = Timer(offerNoticeDuration, () {
      if (mounted) ref.read(lostReportProvider.notifier).clear();
    });
  }

  @override
  void dispose() {
    _timer.cancel();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) => Padding(
    padding: const EdgeInsets.only(bottom: FidjuSpacing.md),
    child: OfferOutcomeNotice(
      text: AppLocalizations.of(context).reportDone,
      icon: Icons.check_circle_outline,
    ),
  );
}
