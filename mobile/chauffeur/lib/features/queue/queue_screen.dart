import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../l10n/generated/app_localizations.dart';
import '../offer/offer_arrival.dart';
import '../offer/offer_controller.dart';
import '../offer/offer_format.dart' show formatXof;
import '../offer/offer_state.dart';
import '../service/widgets/service_button.dart';
import '../service/widgets/service_scaffold.dart';
import 'queue_controller.dart';
import 'queue_models.dart';
import 'queue_state.dart';

/// Ouvre l'écran « En attente d'envoi » par-dessus l'écran d'origine : le bandeau
/// « Hors réseau » touché (« Voir »). [fromRide] : l'origine est une course en cours,
/// le retour dit « Revenir à la course » au lieu de « Revenir au service ».
///
/// Repart d'une liste neuve et la suit tant que l'écran est ouvert. Une proposition ou une
/// course attribuée qui arrive ferme l'écran ([offerArrivedInFront]).
Future<void> openQueueScreen(BuildContext context, {bool fromRide = false}) {
  final ProviderContainer container = ProviderScope.containerOf(context, listen: false);
  final QueueController controller = container.read(queueControllerProvider.notifier)..open();
  // Écran d'origine : retiré avec la file si une course passe devant.
  final ModalRoute<Object?>? originRoute = ModalRoute.of(context);
  return Navigator.of(context)
      .push(
        MaterialPageRoute<void>(
          builder: (BuildContext _) => QueueScreen(fromRide: fromRide, originRoute: originRoute),
        ),
      )
      .whenComplete(controller.close);
}

/// La file locale vue depuis le bandeau « Hors réseau » (maquette `c_file`, proposition
/// 34) : les actions gardées sur le téléphone, une ligne par action avec son type, son
/// repère (montant d'un encaissement) et son heure de mise en file, et leur état.
///
/// Ne fait aucun appel réseau : tout passe par [QueueController]. Aucune action ne se
/// supprime depuis cet écran.
class QueueScreen extends ConsumerWidget {
  const QueueScreen({super.key, this.fromRide = false, this.originRoute});

  /// Écran d'origine : une course en cours (« Revenir à la course »).
  final bool fromRide;

  /// Route de l'écran d'origine ([removeRoutesForOffer]).
  final ModalRoute<Object?>? originRoute;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    // Écouté seulement si le parcours des propositions existe : l'ouvrir d'ici lancerait une
    // lecture au cœur, et cet écran ne fait aucun appel réseau.
    if (ref.exists(offerControllerProvider)) {
      ref.listen<OfferState>(offerControllerProvider, (OfferState? previous, OfferState next) {
        if (offerArrivedInFront(previous, next)) {
          removeRoutesForOffer(context, originRoute: originRoute);
        }
      });
    }
    final QueueState state = ref.watch(queueControllerProvider);
    final QueueController controller = ref.read(queueControllerProvider.notifier);
    final AppLocalizations l10n = AppLocalizations.of(context);
    final TextTheme theme = FidjuTypography.of(context);

    final Widget back = ServiceButton(
      label: fromRide ? l10n.queueBackToRide : l10n.queueBackToService,
      kind: state.waitingCount > 0 ? ServiceButtonKind.secondary : ServiceButtonKind.primary,
      onPressed: () => unawaited(Navigator.of(context).maybePop()),
    );

    if (!state.loaded) {
      return ServiceScaffold(body: const SizedBox.shrink(), actions: <Widget>[back]);
    }

    final bool waiting = state.waitingCount > 0;
    final String title = state.lines.isEmpty
        ? l10n.queueTitleEmpty
        : state.allSent
        ? l10n.queueTitleDone
        : waiting
        ? l10n.queueTitle
        : l10n.queueTitleEnded;
    final List<String> subtitles = <String>[
      if (state.allSent) l10n.queueSubDone,
      if (waiting) l10n.queueSubWaiting(state.waitingCount),
      if (state.refusedCount > 0) l10n.queueSubRefused(state.refusedCount),
    ];

    return ServiceScaffold(
      scrollHint: true,
      body: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: <Widget>[
          Semantics(header: true, child: Text(title, style: theme.headlineLarge)),
          for (final String text in subtitles) ...<Widget>[
            const SizedBox(height: FidjuSpacing.sm),
            Text(text, style: theme.bodyLarge),
          ],
          const SizedBox(height: FidjuSpacing.lg),
          for (final QueueLine line in state.lines) ...<Widget>[
            QueueLineTile(line: line),
            const SizedBox(height: FidjuSpacing.sm),
          ],
          if (waiting) ...<Widget>[
            const SizedBox(height: FidjuSpacing.sm),
            ReasonLine(text: l10n.queueHint),
          ],
        ],
      ),
      actions: waiting
          ? <Widget>[
              if (state.notice != QueueNotice.none) ...<Widget>[
                ReasonLine(
                  text: state.notice == QueueNotice.stillOffline
                      ? l10n.queueStillOffline
                      : l10n.queueStillWaiting,
                ),
                const SizedBox(height: FidjuSpacing.xs),
              ],
              ServiceButton(
                label: state.retrying ? l10n.queueRetrying : l10n.queueRetry,
                icon: Icons.refresh,
                busy: state.retrying,
                onPressed: state.retrying ? null : () => unawaited(controller.retry()),
              ),
              back,
            ]
          : <Widget>[back],
    );
  }
}

/// Libellé du type d'une action de la file, d'après le fichier de traduction.
String queueActionLabel(AppLocalizations l10n, QueueActionKind kind) => switch (kind) {
  QueueActionKind.openShift => l10n.queueActionOpenShift,
  QueueActionKind.closeShift => l10n.queueActionCloseShift,
  QueueActionKind.arrived => l10n.queueActionArrived,
  QueueActionKind.startRide => l10n.queueActionStartRide,
  QueueActionKind.completeRide => l10n.queueActionCompleteRide,
  QueueActionKind.hailedRide => l10n.queueActionHailedRide,
  QueueActionKind.dropoff => l10n.queueActionDropoff,
  QueueActionKind.acceptOffer => l10n.queueActionAcceptOffer,
  QueueActionKind.declineOffer => l10n.queueActionDeclineOffer,
  QueueActionKind.cashPayment => l10n.queueActionCash,
  QueueActionKind.waveQrPayment => l10n.queueActionWaveQr,
  QueueActionKind.safetyAlert => l10n.queueActionAlert,
  QueueActionKind.other => l10n.queueActionOther,
};

IconData _iconOf(QueueActionKind kind) => switch (kind) {
  QueueActionKind.openShift => Icons.play_circle_outline,
  QueueActionKind.closeShift => Icons.stop_circle_outlined,
  QueueActionKind.arrived => Icons.place_outlined,
  QueueActionKind.startRide => Icons.play_arrow,
  QueueActionKind.completeRide => Icons.flag_outlined,
  QueueActionKind.hailedRide => Icons.back_hand_outlined,
  QueueActionKind.dropoff => Icons.pin_drop_outlined,
  QueueActionKind.acceptOffer => Icons.thumb_up_outlined,
  QueueActionKind.declineOffer => Icons.thumb_down_outlined,
  QueueActionKind.cashPayment => Icons.payments_outlined,
  QueueActionKind.waveQrPayment => Icons.qr_code_2,
  QueueActionKind.safetyAlert => Icons.warning_amber_rounded,
  QueueActionKind.other => Icons.list_alt_outlined,
};

/// Une action de la file : pictogramme, type, repère et heure, et l'étiquette d'état
/// (pictogramme et libellé : l'état ne repose pas sur la couleur seule). 56 dp au moins.
class QueueLineTile extends StatelessWidget {
  const QueueLineTile({super.key, required this.line});

  final QueueLine line;

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final TextTheme theme = FidjuTypography.of(context);
    final String time = DakarTime.formatTime(line.queuedAt);
    final String detail = line.amountXof == null
        ? time
        : l10n.queueLineWithRef(l10n.queueAmount(formatXof(line.amountXof!)), time);
    return MergeSemantics(
      child: ConstrainedBox(
        constraints: const BoxConstraints(minHeight: 56),
        child: DecoratedBox(
          decoration: BoxDecoration(
            color: FidjuColors.gray50,
            borderRadius: BorderRadius.circular(FidjuRadii.card),
            border: Border.all(color: FidjuColors.gray200, width: 2),
          ),
          child: Padding(
            padding: const EdgeInsets.symmetric(
              horizontal: FidjuSpacing.md,
              vertical: FidjuSpacing.md,
            ),
            child: LayoutBuilder(
              builder: (BuildContext context, BoxConstraints constraints) {
                // Texte agrandi ou place manquante : l'étiquette passe sous le libellé et
                // l'heure, alignée à gauche, pour que le libellé ne soit jamais coupé en plein mot.
                final bool stacked =
                    MediaQuery.textScalerOf(context).scale(1) > 1.15 || constraints.maxWidth < 280;
                final Widget texts = Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: <Widget>[
                    Text(
                      queueActionLabel(l10n, line.kind),
                      style: theme.bodyLarge!.copyWith(
                        fontWeight: FontWeight.w700,
                        color: FidjuColors.black,
                      ),
                    ),
                    Text(detail, style: theme.bodyMedium!.copyWith(color: FidjuColors.gray600)),
                    if (stacked) ...<Widget>[
                      const SizedBox(height: FidjuSpacing.sm),
                      Align(
                        alignment: AlignmentDirectional.centerStart,
                        child: QueueStatusTag(status: line.status),
                      ),
                    ],
                  ],
                );
                return Row(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: <Widget>[
                    ExcludeSemantics(
                      child: Icon(_iconOf(line.kind), color: FidjuColors.black, size: 24),
                    ),
                    const SizedBox(width: FidjuSpacing.md),
                    Expanded(child: texts),
                    if (!stacked) ...<Widget>[
                      const SizedBox(width: FidjuSpacing.sm),
                      QueueStatusTag(status: line.status),
                    ],
                  ],
                );
              },
            ),
          ),
        ),
      ),
    );
  }
}

/// Étiquette d'état d'une ligne : « En attente », « Envoyée » ou « Refusée ».
class QueueStatusTag extends StatelessWidget {
  const QueueStatusTag({super.key, required this.status});

  final QueueLineStatus status;

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final (String label, IconData icon, Color foreground, Color background, Color border) =
        switch (status) {
          QueueLineStatus.waiting => (
            l10n.queueTagWaiting,
            Icons.schedule,
            FidjuColors.black,
            FidjuColors.yellowLight,
            FidjuColors.yellow,
          ),
          QueueLineStatus.sent => (
            l10n.queueTagSent,
            Icons.check_circle_outline,
            FidjuColors.green,
            FidjuColors.greenLight,
            FidjuColors.green,
          ),
          QueueLineStatus.refused => (
            l10n.queueTagRefused,
            Icons.error_outline,
            FidjuColors.red,
            FidjuColors.redLight,
            FidjuColors.red,
          ),
        };
    return DecoratedBox(
      decoration: BoxDecoration(
        color: background,
        borderRadius: BorderRadius.circular(FidjuRadii.dialog * 2),
        border: Border.all(color: border, width: 2),
      ),
      child: Padding(
        padding: const EdgeInsets.symmetric(horizontal: FidjuSpacing.smPlus, vertical: FidjuSpacing.xs),
        child: Row(
          mainAxisSize: MainAxisSize.min,
          children: <Widget>[
            ExcludeSemantics(child: Icon(icon, size: 16, color: foreground)),
            const SizedBox(width: FidjuSpacing.xs),
            Text(
              label,
              style: FidjuTypography.of(context).bodySmall!.copyWith(
                color: foreground,
                fontWeight: FontWeight.w700,
              ),
            ),
          ],
        ),
      ),
    );
  }
}
