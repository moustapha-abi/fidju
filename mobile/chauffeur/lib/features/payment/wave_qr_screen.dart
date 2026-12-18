import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../l10n/generated/app_localizations.dart';
import '../offer/offer_format.dart';
import '../queue/queue_screen.dart';
import '../report/widgets/report_entry.dart';
import '../ride/ride_controller.dart';
import '../ride/ride_models.dart';
import '../ride/ride_state.dart';
import '../ride/widgets/offline_strip.dart';
import '../ride/widgets/ride_button.dart';
import '../ride/widgets/ride_scaffold.dart';
import '../service/widgets/day_counters_view.dart';
import 'cash_models.dart' show CashPayment;
import 'wave_qr_availability.dart';
import 'wave_qr_controller.dart';
import 'wave_qr_gateway.dart';
import 'wave_qr_state.dart';
import 'widgets/cash_parts.dart';
import 'widgets/wave_qr_parts.dart';

/// Écrans « Paiement par Wave » (maquette 03), « Course payée » par déclaration
/// (maquettes 05 et 06, « Payée · en file » sans réseau) de l'app chauffeur, en portrait
/// (issue #562, ADR 0081 et 0082, contrat 3.21.0).
///
/// Prend la course `TERMINEE` telle que l'écran précédent l'a lue. Ne fait aucun appel
/// réseau : tout passe par [WaveQrController]. L'écran ne sait pas naviguer : à « Je suis
/// disponible », il rend la main par [onAvailable] ; à « Le passager paie en espèces », par
/// [onCash], qui ouvre l'encaissement en espèces du montant dû.
///
/// Un seul toucher déclare, sans confirmation ni saisie (proposition 43). Le paiement
/// « une partie par Wave » n'est pas proposé : le contrat ne l'ouvre pas (question 83).
///
/// Réglage du cœur inactif (ADR 0089) : l'écran n'offre plus la déclaration. Un refus
/// `422 PAYMENT_PROVIDER_NOT_AVAILABLE` (déclaration directe, ou gardée sur le téléphone puis
/// refusée), une déclaration « non prise en compte » ou un écran prêt dont le réglage est
/// devenu inactif disent que la course reste non payée et ne laissent que « Encaisser en
/// espèces », sans inviter à faire payer de nouveau un passager qui a déjà payé par Wave.
class WaveQrScreen extends ConsumerStatefulWidget {
  const WaveQrScreen({
    super.key,
    required this.ride,
    required this.onAvailable,
    required this.onCash,
    this.canReport = false,
  });

  final DriverRide ride;

  /// Vrai quand « Course payée » offre « Signaler le passager » sous « Je suis disponible »
  /// (L1-SAF-02) : course d'un passager, jamais une course hélée.
  final bool canReport;

  /// « Je suis disponible » : l'appelant revient à l'état Disponible.
  final VoidCallback onAvailable;

  /// « Le passager paie en espèces » : l'appelant ouvre l'encaissement en espèces.
  final VoidCallback onCash;

  @override
  ConsumerState<WaveQrScreen> createState() => _WaveQrScreenState();
}

class _WaveQrScreenState extends ConsumerState<WaveQrScreen> {
  late final WaveQrController _controller = ref.read(waveQrControllerProvider.notifier);

  @override
  void initState() {
    super.initState();
    _controller.screenOpen = true;
    _open();
  }

  @override
  void dispose() {
    // Écran quitté : un refus tardif est annoncé sur l'accueil (ADR 0089).
    _controller.screenOpen = false;
    super.dispose();
  }

  @override
  void didUpdateWidget(WaveQrScreen oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.ride.id != widget.ride.id) _open();
  }

  /// Hors de la construction : un provider ne se modifie pas pendant `build`.
  void _open() {
    scheduleMicrotask(() {
      if (mounted) unawaited(ref.read(waveQrControllerProvider.notifier).open(widget.ride));
    });
  }

  @override
  Widget build(BuildContext context) {
    final WaveQrState state = ref.watch(waveQrControllerProvider);
    final WaveQrController controller = ref.read(waveQrControllerProvider.notifier);
    final bool offered = ref.watch(waveQrOfferedProvider);
    final AppLocalizations l10n = AppLocalizations.of(context);

    // Le paiement Wave en ligne aboutit pendant que l'écran est ouvert : l'écran de la
    // course relit la course et la voit `PAYEE`. Plus aucun geste de paiement.
    ref.listen<DriverRide?>(rideControllerProvider.select((RideState s) => s.ride), (
      DriverRide? previous,
      DriverRide? next,
    ) {
      if (next != null && next.status == RideStatus.paid) controller.ridePaidElsewhere(next);
    });

    Widget scaffold({required Widget body, List<Widget> actions = const <Widget>[]}) => RideScaffold(
      banner: state.offline
          ? RideOfflineStrip(
              message: l10n.rideOfflineBanner,
              onSee: () => unawaited(openQueueScreen(context, fromRide: true)),
              seeLabel: l10n.queueSee,
              seeSemanticLabel: l10n.queueSeeSemantics,
            )
          : null,
      body: body,
      actions: actions,
    );

    final VoidCallback? onRefresh = state.offline && controller.watchesNetwork ? null : controller.refresh;
    final Widget refresh = RideButton(label: l10n.rideRefresh, onPressed: onRefresh);
    final List<Widget> availableThenRefresh = <Widget>[
      RideButton(label: l10n.cashAvailable, onPressed: widget.onAvailable),
      RideButton(label: l10n.rideRefresh, onPressed: onRefresh, secondary: true),
    ];
    final int? amount = state.shownAmountXof;
    final String? amountText = amount == null ? null : l10n.offerAmountValue(formatXof(amount));
    final Widget pill = Align(
      alignment: AlignmentDirectional.centerStart,
      child: CashPill(label: l10n.rideStatusCompleted),
    );
    // Une lecture qui a échoué pendant l'attente n'est qu'une indication.
    final String? readFailure = state.readFailure == null
        ? null
        : waveQrFailureText(l10n, state.readFailure);
    final String? readTrace = readFailure == null ? null : state.traceId;

    Widget notice({
      required IconData icon,
      required String title,
      String? text,
      String? traceId,
    }) => Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: <Widget>[
        pill,
        const SizedBox(height: FidjuSpacing.xl),
        CashNotice(
          icon: icon,
          title: title,
          text: text,
          failure: readFailure,
          traceId: traceId,
        ),
      ],
    );

    // Déclaration plus offerte (ADR 0089) : « Encaisser en espèces » est le seul geste. Le
    // message ne dit jamais de faire payer de nouveau un passager qui a déjà payé par Wave.
    Widget unavailable({required String title, required String text, String? traceId}) => scaffold(
      body: notice(icon: Icons.info_outline, title: title, text: text, traceId: traceId),
      actions: <Widget>[
        RideButton(
          label: l10n.rideCollectCash,
          icon: Icons.payments_outlined,
          keyGesture: true,
          onPressed: widget.onCash,
        ),
      ],
    );

    switch (state.phase) {
      case WaveQrPhase.loading:
        return scaffold(
          body: Padding(
            padding: const EdgeInsets.symmetric(vertical: FidjuSpacing.xxxl),
            child: Center(child: CashBusy(message: l10n.rideLoading)),
          ),
        );
      case WaveQrPhase.ready:
      case WaveQrPhase.sending:
        if (amountText == null) return scaffold(body: const SizedBox.shrink());
        final bool sending = state.phase == WaveQrPhase.sending;
        // Réglage devenu inactif écran ouvert : plus de déclaration (un envoi en cours suit son cours).
        if (!offered && !sending) {
          return unavailable(
            title: l10n.waveQrUnavailableTitle,
            text: l10n.waveQrFailureUnavailable,
            traceId: readTrace,
          );
        }
        return scaffold(
          body: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: <Widget>[
              pill,
              const SizedBox(height: FidjuSpacing.lg),
              // Les avertissements d'abord : sous la carte, ils seraient masqués par les
              // boutons fixes sans défilement.
              if (state.amountChanged && !sending) ...<Widget>[
                _WaveQrAlert(text: l10n.waveQrAmountChanged(amountText)),
                const SizedBox(height: FidjuSpacing.md),
              ],
              if (readFailure != null) ...<Widget>[
                _WaveQrAlert(text: readFailure),
                const SizedBox(height: FidjuSpacing.md),
              ],
              WaveQrCard(
                title: l10n.waveQrTitle,
                dueLabel: l10n.waveQrDueLabel,
                amount: amountText,
                showText: l10n.waveQrShowText,
                stickerLabel: l10n.waveQrStickerLabel,
                checkTitle: l10n.waveQrCheckTitle,
                checks: <String>[
                  l10n.waveQrCheckAmount(amountText),
                  l10n.waveQrCheckMerchant,
                  l10n.waveQrCheckSuccess,
                ],
                offlineHint: state.offline ? l10n.waveQrOfflineHint : null,
              ),
            ],
          ),
          actions: <Widget>[
            // Un seul toucher, sans confirmation : le geste clé de l'écran.
            RideButton(
              label: sending ? l10n.waveQrDeclareSending : l10n.waveQrDeclare,
              icon: Icons.check,
              keyGesture: true,
              busy: sending,
              onPressed: sending ? null : controller.declare,
            ),
            RideButton(
              label: l10n.waveQrCash,
              secondary: true,
              onPressed: sending ? null : widget.onCash,
            ),
          ],
        );
      case WaveQrPhase.queued:
        // Maquette 06 : « Payée · en file », la déclaration est gardée sur le téléphone.
        return scaffold(
          body: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: <Widget>[
              Align(
                alignment: AlignmentDirectional.centerStart,
                child: CashPill(label: l10n.waveQrQueuedPill, paid: true),
              ),
              const SizedBox(height: FidjuSpacing.lg),
              CashPaidCard(
                title: l10n.waveQrQueuedTitle,
                mode: l10n.waveQrPaidMode,
                amount: amountText,
                text: l10n.waveQrQueuedText,
              ),
              // Les compteurs ne changent pas sur « Payée · en file » (charte) : valeurs du cœur,
              // sans cet encaissement tant qu'il n'est pas reçu. Clé propre à cet état : au
              // passage à « Course payée », la vue est recréée et les compteurs relus.
              const SizedBox(height: FidjuSpacing.md),
              const DayCountersView(key: ValueKey<String>('compteurs-en-file')),
              if (readFailure != null) ...<Widget>[
                const SizedBox(height: FidjuSpacing.md),
                Text(
                  readFailure,
                  style: FidjuTypography.of(context).bodyMedium!.copyWith(
                    color: FidjuColors.white,
                    fontWeight: FontWeight.w600,
                  ),
                ),
                if (readTrace != null) ...<Widget>[
                  const SizedBox(height: FidjuSpacing.sm),
                  Text(
                    l10n.rideTrace(readTrace),
                    style: FidjuTypography.of(context).bodySmall!.copyWith(color: FidjuColors.gray200),
                  ),
                ],
              ],
            ],
          ),
          // La déclaration reste en file avec sa clé : aucun nouvel envoi.
          actions: <Widget>[RideButton(label: l10n.cashAvailable, onPressed: widget.onAvailable)],
        );
      case WaveQrPhase.uncertain:
        return scaffold(
          body: notice(
            icon: Icons.help_outline,
            title: l10n.waveQrUncertainTitle,
            text: l10n.waveQrUncertainText,
            traceId: readTrace,
          ),
          // « Actualiser » relit la course ; pas de nouvel envoi, qui aurait une autre clé.
          actions: <Widget>[refresh],
        );
      case WaveQrPhase.refused:
        if (state.failure == WaveQrFailure.providerNotAvailable) {
          return unavailable(
            title: l10n.waveQrUnavailableTitle,
            text: l10n.waveQrFailureUnavailable,
            traceId: state.traceId,
          );
        }
        return scaffold(
          body: notice(
            icon: Icons.error_outline,
            title: state.failure == WaveQrFailure.notFound
                ? l10n.waveQrNotDeclarableTitle
                : l10n.waveQrRefusedTitle,
            text: waveQrFailureText(l10n, state.failure),
            traceId: state.traceId,
          ),
          // Course introuvable ou non attribuée : rien à refaire depuis l'écran.
          actions: switch (state.failure) {
            WaveQrFailure.notFound => availableThenRefresh,
            _ => <Widget>[refresh],
          },
        );
      case WaveQrPhase.expired:
        // La déclaration gardée n'a pas été enregistrée et le réglage est inactif : « Déclarez-la
        // de nouveau » n'est plus dit, la déclaration n'est plus offerte.
        if (!offered) {
          return unavailable(
            title: l10n.waveQrExpiredTitle,
            text: l10n.waveQrExpiredClosedText,
            traceId: readTrace,
          );
        }
        return scaffold(
          body: notice(
            icon: Icons.error_outline,
            title: l10n.waveQrExpiredTitle,
            text: l10n.waveQrExpiredText,
            traceId: readTrace,
          ),
          // Le geste est de nouveau possible : une nouvelle demande, une nouvelle clé.
          actions: <Widget>[
            if (amountText != null)
              RideButton(
                label: l10n.waveQrDeclare,
                icon: Icons.check,
                keyGesture: true,
                onPressed: controller.declare,
              ),
            // Le passager peut aussi payer en espèces : même geste que sur l'écran prêt.
            RideButton(label: l10n.waveQrCash, secondary: true, onPressed: widget.onCash),
          ],
        );
      case WaveQrPhase.cashQueued:
        return scaffold(
          body: notice(
            icon: Icons.info_outline,
            title: l10n.waveQrOtherQueuedTitle,
            text: l10n.waveQrOtherQueuedText,
            traceId: readTrace,
          ),
          // Rien à payer depuis l'écran : le paiement en file suit son cours.
          actions: availableThenRefresh,
        );
      case WaveQrPhase.paid:
        final CashPayment? payment = state.payment;
        return scaffold(
          body: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: <Widget>[
              Align(
                alignment: AlignmentDirectional.centerStart,
                child: CashPill(label: l10n.rideStatusPaid, paid: true),
              ),
              const SizedBox(height: FidjuSpacing.lg),
              if (payment != null)
                CashPaidCard(
                  title: l10n.cashPaidTitle,
                  mode: l10n.waveQrPaidMode,
                  amount: l10n.offerAmountValue(formatXof(payment.amountXof)),
                  text: l10n.waveQrPaidText,
                )
              else
                // Course trouvée déjà payée : ni mode ni montant affirmés.
                CashPaidCard(title: l10n.cashPaidTitle, text: l10n.waveQrPaidAlready),
              // Les deux compteurs du jour, avant « Je suis disponible » (charte).
              const SizedBox(height: FidjuSpacing.md),
              const DayCountersView(key: ValueKey<String>('compteurs-payee')),
            ],
          ),
          actions: <Widget>[
            RideButton(label: l10n.cashAvailable, onPressed: widget.onAvailable),
            if (widget.canReport)
              ReportPaidEntry(rideId: widget.ride.id, pickupLabel: widget.ride.pickupLabel),
          ],
        );
      case WaveQrPhase.notDeclarable:
        return scaffold(
          body: notice(
            icon: Icons.info_outline,
            title: l10n.waveQrNotDeclarableTitle,
            text: l10n.waveQrNotDeclarableText,
            traceId: readTrace,
          ),
          actions: <Widget>[refresh],
        );
    }
  }
}

/// Texte d'un refus ou d'un échec de lecture, d'après le fichier de traduction.
String waveQrFailureText(AppLocalizations l10n, WaveQrFailure? failure) => switch (failure) {
  WaveQrFailure.alreadyCompleted => l10n.waveQrPaidAlready,
  WaveQrFailure.notAllowedInStatus => l10n.waveQrFailureNotAllowed,
  WaveQrFailure.amountMismatch => l10n.waveQrFailureAmountMismatch,
  WaveQrFailure.notFound => l10n.cashFailureNotFound,
  WaveQrFailure.forbidden => l10n.rideFailureForbidden,
  WaveQrFailure.sessionRequired => l10n.rideFailureSessionRequired,
  WaveQrFailure.providerNotAvailable => l10n.waveQrFailureUnavailable,
  WaveQrFailure.refused => l10n.waveQrFailureRefused,
  WaveQrFailure.network => l10n.rideFailureNetwork,
  // Hors d'un refus du cœur, l'état est incertain : on n'affirme pas « refusé ».
  WaveQrFailure.unexpected || null => l10n.rideFailureUnexpected,
};

/// Avertissement de l'écran Wave : pictogramme d'alerte jaune doublé du texte, blanc sur
/// noir (contraste AA), sans rouge.
class _WaveQrAlert extends StatelessWidget {
  const _WaveQrAlert({required this.text});

  final String text;

  @override
  Widget build(BuildContext context) {
    return Semantics(
      liveRegion: true,
      container: true,
      child: DecoratedBox(
        decoration: BoxDecoration(
          border: Border.all(color: FidjuColors.yellow, width: 2),
          borderRadius: BorderRadius.circular(FidjuRadii.card),
        ),
        child: Padding(
          padding: const EdgeInsets.all(FidjuSpacing.md),
          child: Row(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: <Widget>[
              const ExcludeSemantics(
                child: Icon(Icons.warning_amber_rounded, size: 28, color: FidjuColors.yellow),
              ),
              const SizedBox(width: FidjuSpacing.md),
              Expanded(
                child: Text(
                  text,
                  style: FidjuTypography.of(context).bodyMedium!.copyWith(
                    color: FidjuColors.white,
                    fontWeight: FontWeight.w700,
                  ),
                ),
              ),
            ],
          ),
        ),
      ),
    );
  }
}
