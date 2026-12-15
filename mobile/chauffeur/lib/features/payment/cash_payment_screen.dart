import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../l10n/generated/app_localizations.dart';
import '../offer/offer_format.dart';
import '../offer/offer_models.dart' show OfferPaymentMethod;
import '../queue/queue_screen.dart';
import '../report/widgets/report_entry.dart';
import '../ride/ride_controller.dart';
import '../ride/ride_models.dart';
import '../ride/ride_state.dart';
import '../ride/widgets/offline_strip.dart';
import '../ride/widgets/ride_button.dart';
import '../ride/widgets/ride_scaffold.dart';
import '../service/widgets/day_counters_view.dart';
import 'cash_controller.dart';
import 'cash_models.dart';
import 'cash_state.dart';
import 'widgets/cash_parts.dart';

/// Écrans « Encaissement en espèces » (maquette `c_encaisser`) et « Course payée »
/// (`c_paye`) de l'app chauffeur, en portrait (L1-PAY-01, partie chauffeur 1).
///
/// Prend la course `TERMINEE` telle que « Course terminée » l'a lue. Ne fait aucun
/// appel réseau : tout passe par [CashController]. L'écran ne sait pas naviguer : à
/// « Je suis disponible », il rend la main à l'appelant par [onAvailable], qui
/// revient à l'état Disponible.
///
/// Hors de cette partie : la saisie d'un montant différent du montant dû et son
/// motif d'écart (le trop-perçu est une question ouverte, ADR 0023), l'attente du
/// paiement Wave (L1-PAY-02), les compteurs du jour et le reçu.
class CashPaymentScreen extends ConsumerStatefulWidget {
  const CashPaymentScreen({
    super.key,
    required this.ride,
    required this.onAvailable,
    this.followPayment = false,
    this.canReport = false,
  });

  final DriverRide ride;

  /// Vrai quand « Course payée » offre « Signaler le passager » sous « Je suis disponible »
  /// (L1-SAF-02) : course d'un passager, jamais une course hélée, jamais l'ouverture depuis
  /// la fin de service ni depuis le rappel d'un encaissement en file.
  final bool canReport;

  /// « Je suis disponible » : l'appelant revient à l'état Disponible.
  final VoidCallback onAvailable;

  /// Vrai quand aucun écran de la course ne suit le paiement Wave (ouverture depuis le
  /// refus de fermeture) : l'écran relit lui-même la course, à la cadence de l'attente
  /// Wave, tant qu'il est ouvert.
  final bool followPayment;

  @override
  ConsumerState<CashPaymentScreen> createState() => _CashPaymentScreenState();
}

class _CashPaymentScreenState extends ConsumerState<CashPaymentScreen> {
  Timer? _follow;

  @override
  void initState() {
    super.initState();
    _open();
    if (widget.followPayment) {
      _follow = Timer.periodic(
        ref.read(waveRefreshIntervalProvider),
        (Timer _) => unawaited(ref.read(cashControllerProvider.notifier).followPayment()),
      );
    }
  }

  @override
  void dispose() {
    _follow?.cancel();
    super.dispose();
  }

  @override
  void didUpdateWidget(CashPaymentScreen oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.ride.id != widget.ride.id) _open();
  }

  /// Hors de la construction : un provider ne se modifie pas pendant `build`.
  void _open() {
    scheduleMicrotask(() {
      if (mounted) unawaited(ref.read(cashControllerProvider.notifier).open(widget.ride));
    });
  }

  @override
  Widget build(BuildContext context) {
    final CashState state = ref.watch(cashControllerProvider);
    final CashController controller = ref.read(cashControllerProvider.notifier);
    final AppLocalizations l10n = AppLocalizations.of(context);
    final TextTheme theme = FidjuTypography.of(context);

    // Le paiement Wave arrive pendant que l'encaissement est ouvert : l'écran de la
    // course relit la course et la voit `PAYEE`. Sans rien d'envoyé, la demande d'espèces
    // se retire (un seul paiement, pas de double encaissement physique).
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

    // Hors réseau (bandeau affiché) : « Actualiser » est inactif, le bandeau donne la
    // raison ; au retour du réseau, il redevient actif et la course est relue. Sans
    // source de réseau, il reste actif.
    final VoidCallback? onRefresh = state.offline && controller.watchesNetwork ? null : controller.refresh;
    final Widget refresh = RideButton(label: l10n.rideRefresh, onPressed: onRefresh);
    // États où l'encaissement ne peut plus aboutir depuis l'écran, ou attend le réseau :
    // « Je suis disponible » est le geste principal (aucun appel, le cœur tient le
    // chauffeur pour disponible dès que la course est terminée), « Actualiser » passe
    // dessous en bouton secondaire.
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
    // Une lecture qui a échoué pendant l'attente n'est qu'une indication : l'état
    // reste affiché ; sa référence de support n'est montrée qu'avec son libellé.
    final String? readFailure = state.readFailure == null
        ? null
        : cashFailureText(l10n, state.readFailure);
    final String? readTrace = readFailure == null ? null : state.traceId;

    switch (state.phase) {
      case CashPhase.loading:
        return scaffold(
          body: Padding(
            padding: const EdgeInsets.symmetric(vertical: FidjuSpacing.xxxl),
            child: Center(child: CashBusy(message: l10n.rideLoading)),
          ),
        );
      case CashPhase.ready:
      case CashPhase.sending:
        if (amountText == null) return scaffold(body: const SizedBox.shrink());
        final bool sending = state.phase == CashPhase.sending;
        return scaffold(
          body: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: <Widget>[
              pill,
              const SizedBox(height: FidjuSpacing.lg),
              Semantics(
                header: true,
                child: Text(
                  l10n.cashTitle,
                  style: theme.headlineLarge!.copyWith(color: FidjuColors.white),
                ),
              ),
              const SizedBox(height: FidjuSpacing.md),
              CashAmountCard(label: l10n.offerAmountLabel, amount: amountText),
              if (readFailure != null) ...<Widget>[
                const SizedBox(height: FidjuSpacing.md),
                Text(
                  readFailure,
                  style: theme.bodyMedium!.copyWith(
                    color: FidjuColors.white,
                    fontWeight: FontWeight.w600,
                  ),
                ),
              ],
            ],
          ),
          actions: <Widget>[
            RideButton(
              label: sending ? l10n.cashConfirmSending : l10n.cashConfirm(amountText),
              icon: Icons.check,
              keyGesture: true,
              busy: sending,
              onPressed: sending ? null : controller.confirm,
            ),
          ],
        );
      case CashPhase.queued:
        // Choix C du product owner titulaire (9 décembre 2026, PR 564), comme la
        // déclaration Wave en file : pastille « Payée · en file », mais le titre dit
        // que FIDJU n'a pas encore reçu l'encaissement. Jamais « Course payée ».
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
                title: l10n.cashQueuedTitle,
                mode: l10n.offerPaymentCash,
                amount: amountText,
                text: l10n.cashQueuedNotPaid,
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
          // L'encaissement reste en file avec sa clé : aucun nouvel envoi.
          actions: availableThenRefresh,
        );
      case CashPhase.uncertain:
        return scaffold(
          body: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: <Widget>[
              pill,
              const SizedBox(height: FidjuSpacing.xl),
              CashNotice(
                icon: Icons.help_outline,
                title: l10n.cashUncertainTitle,
                text: l10n.cashUncertainText,
                failure: readFailure,
                traceId: readTrace,
              ),
            ],
          ),
          // « Actualiser » relit la course ; pas de nouvel envoi, qui aurait une autre clé.
          actions: <Widget>[refresh],
        );
      case CashPhase.refused:
        return scaffold(
          body: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: <Widget>[
              pill,
              const SizedBox(height: FidjuSpacing.xl),
              CashNotice(
                icon: Icons.error_outline,
                // Course introuvable ou non attribuée : « Encaissement impossible ».
                title: state.failure == CashFailure.notFound
                    ? l10n.cashNotCollectableTitle
                    : l10n.cashRefusedTitle,
                text: cashFailureText(l10n, state.failure),
                failure: readFailure,
                traceId: state.traceId,
              ),
            ],
          ),
          // Remise de caisse déjà validée, course introuvable ou non attribuée : rien
          // à refaire depuis l'écran, le chauffeur peut reprendre la route.
          actions: switch (state.failure) {
            CashFailure.handoverValidated || CashFailure.notFound => availableThenRefresh,
            _ => <Widget>[refresh],
          },
        );
      case CashPhase.expired:
        return scaffold(
          body: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: <Widget>[
              pill,
              const SizedBox(height: FidjuSpacing.xl),
              CashNotice(
                icon: Icons.error_outline,
                title: l10n.cashExpiredTitle,
                text: l10n.cashExpiredText,
                failure: readFailure,
                traceId: readTrace,
              ),
            ],
          ),
          // Le geste est de nouveau possible : une nouvelle demande, une nouvelle clé.
          actions: <Widget>[
            if (amountText != null)
              RideButton(
                label: l10n.cashConfirm(amountText),
                icon: Icons.check,
                keyGesture: true,
                onPressed: controller.confirm,
              ),
          ],
        );
      case CashPhase.paid:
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
                  mode: switch (payment.method) {
                    OfferPaymentMethod.cash => l10n.offerPaymentCash,
                    OfferPaymentMethod.wave => l10n.offerPaymentWave,
                    OfferPaymentMethod.orangeMoney => l10n.offerPaymentOrangeMoney,
                    null => null,
                  },
                  amount: l10n.offerAmountValue(formatXof(payment.amountXof)),
                )
              else
                // Course trouvée déjà payée : ni mode ni montant affirmés.
                CashPaidCard(title: l10n.cashPaidTitle, text: l10n.cashPaidAlreadyText),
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
      case CashPhase.waveQueued:
        return scaffold(
          body: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: <Widget>[
              pill,
              const SizedBox(height: FidjuSpacing.xl),
              CashNotice(
                icon: Icons.info_outline,
                title: l10n.cashWaveQueuedTitle,
                text: l10n.cashWaveQueuedText,
                failure: readFailure,
                traceId: readTrace,
              ),
            ],
          ),
          // Rien à payer depuis l'écran : le paiement en file suit son cours.
          actions: availableThenRefresh,
        );
      case CashPhase.notCollectable:
        return scaffold(
          body: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: <Widget>[
              pill,
              const SizedBox(height: FidjuSpacing.xl),
              CashNotice(
                icon: Icons.info_outline,
                title: l10n.cashNotCollectableTitle,
                text: l10n.cashNotCollectableText,
                failure: readFailure,
                traceId: readTrace,
              ),
            ],
          ),
          actions: <Widget>[refresh],
        );
    }
  }
}

/// Texte d'un refus ou d'un échec de lecture, d'après le fichier de traduction.
String cashFailureText(AppLocalizations l10n, CashFailure? failure) => switch (failure) {
  CashFailure.alreadyCompleted => l10n.cashPaidAlreadyText,
  CashFailure.handoverValidated => l10n.cashFailureHandoverValidated,
  CashFailure.amountChanged => l10n.cashFailureAmountChanged,
  CashFailure.notFound => l10n.cashFailureNotFound,
  CashFailure.forbidden => l10n.rideFailureForbidden,
  CashFailure.sessionRequired => l10n.rideFailureSessionRequired,
  CashFailure.refused => l10n.rideFailureRefused,
  CashFailure.network => l10n.rideFailureNetwork,
  // Hors d'un refus du cœur, l'état est incertain : on n'affirme pas « refusé ».
  CashFailure.unexpected || null => l10n.rideFailureUnexpected,
};
