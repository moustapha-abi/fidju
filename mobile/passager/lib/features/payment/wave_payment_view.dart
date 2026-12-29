import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../l10n/generated/app_localizations.dart';
import '../alert/alert_status_strip.dart';
import '../ride/price/xof_format.dart';
import '../ride/tracking/ride_tracking.dart';
import '../ride/tracking/tracked_ride.dart';
import 'arrival_widgets.dart';
import 'wave_payment_controller.dart';

/// Ce que l'écran montre, déduit de l'étape, de l'échéance et du réseau.
enum _Screen {
  arrival,
  checking,
  readFailed,
  opening,
  pending,
  alreadyPending,
  pendingOffline,
  notOpened,
  uncertain,
  providerError,
  closed,
  notPayable,
  refused,
  abandoned,
  deadlinePending,
  deadlineNoRequest,
  cash,
}

_Screen _screenOf(WavePaymentState state, {required bool offline}) {
  final _Screen screen = switch (state.step) {
    WaveStep.idle => state.deadlinePassed ? _Screen.deadlineNoRequest : _Screen.arrival,
    WaveStep.checking || WaveStep.alreadyPaid => _Screen.checking,
    WaveStep.readFailed => _Screen.readFailed,
    WaveStep.opening => _Screen.opening,
    WaveStep.pending => state.deadlinePassed ? _Screen.deadlinePending : _Screen.pending,
    WaveStep.alreadyPending =>
      state.deadlinePassed ? _Screen.deadlinePending : _Screen.alreadyPending,
    WaveStep.notOpened => _Screen.notOpened,
    WaveStep.uncertain => _Screen.uncertain,
    WaveStep.providerError => _Screen.providerError,
    WaveStep.closed => _Screen.closed,
    WaveStep.notPayable => _Screen.notPayable,
    WaveStep.refused => _Screen.refused,
    WaveStep.abandoned => _Screen.abandoned,
    // Session échue : retour à l'écran de départ « Payer avec Wave ».
    WaveStep.expired => state.deadlinePassed ? _Screen.deadlineNoRequest : _Screen.arrival,
    WaveStep.cash => _Screen.cash,
  };
  return offline && (screen == _Screen.pending || screen == _Screen.alreadyPending)
      ? _Screen.pendingOffline
      : screen;
}

/// Course terminée à payer par Wave : arrivée, attente, refus, abandon, délai, espèces
/// (L1-PAY-02, proposition 77).
class WavePaymentView extends ConsumerStatefulWidget {
  const WavePaymentView({super.key, required this.ride, required this.onBackHome});

  final TrackedRide ride;
  final VoidCallback onBackHome;

  @override
  ConsumerState<WavePaymentView> createState() => _WavePaymentViewState();
}

class _WavePaymentViewState extends ConsumerState<WavePaymentView> with WidgetsBindingObserver {
  late final WavePaymentController _payment;

  /// L'app a quitté l'écran (Wave ou autre) : au retour, les paiements sont relus.
  bool _left = false;

  @override
  void initState() {
    super.initState();
    _payment = ref.read(wavePaymentProvider.notifier);
    WidgetsBinding.instance.addObserver(this);
    // Un fournisseur ne se modifie pas pendant la construction.
    unawaited(
      Future<void>.microtask(() {
        if (mounted) _payment.attach(widget.ride);
      }),
    );
  }

  @override
  void didUpdateWidget(WavePaymentView oldWidget) {
    super.didUpdateWidget(oldWidget);
    final TrackedRide ride = widget.ride;
    if (oldWidget.ride.id != ride.id) {
      unawaited(Future<void>.microtask(() {
        if (mounted) _payment.attach(ride);
      }));
    } else if (oldWidget.ride.revision != ride.revision) {
      unawaited(Future<void>.microtask(() {
        if (mounted) _payment.rideChanged(ride);
      }));
    }
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    switch (state) {
      case AppLifecycleState.hidden || AppLifecycleState.paused || AppLifecycleState.detached:
        _left = true;
        _payment.pause();
      case AppLifecycleState.resumed:
        if (_left) _payment.resume();
        _left = false;
      case AppLifecycleState.inactive:
        break;
    }
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    _payment.detach();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final TextTheme text = FidjuTypography.of(context);
    final TrackedRide ride = widget.ride;
    final TrackingIssue? issue = ref.watch(
      rideTrackingProvider.select((TrackingState s) => s.issue),
    );
    final bool offline = issue == TrackingIssue.offline;
    // Retour du réseau : les paiements sont relus.
    ref.listen<TrackingIssue?>(rideTrackingProvider.select((TrackingState s) => s.issue), (
      TrackingIssue? previous,
      TrackingIssue? next,
    ) {
      if (previous == TrackingIssue.offline && next != TrackingIssue.offline) {
        unawaited(_payment.reload());
      }
    });
    final WavePaymentState watched = ref.watch(wavePaymentProvider);
    // Avant le premier rattachement, aucun état d'une autre course n'est montré.
    final WavePaymentState state = watched.rideId == ride.id
        ? watched
        : WavePaymentState(step: offline ? WaveStep.idle : WaveStep.checking);
    final _Screen screen = _screenOf(state, offline: offline);
    // Le cœur dit encore « en attente » : un paiement validé juste avant l'échéance peut arriver.
    final bool expired = state.step == WaveStep.expired;

    final List<Widget> notices = <Widget>[
      if (offline) ...<Widget>[
        OfflineBanner(
          key: const ValueKey<String>('tracking-offline'),
          message: l10n.waveOfflineBanner,
        ),
        const SizedBox(height: FidjuSpacing.lg),
      ],
      if (issue == TrackingIssue.unavailable) ...<Widget>[
        StatusBanner(message: l10n.trackingUnavailable, variant: StatusBannerVariant.warning),
        const SizedBox(height: FidjuSpacing.lg),
      ],
      AlertNotice(rideId: ride.id),
    ];

    final Widget body = SingleChildScrollView(
      key: const ValueKey<String>('tracking-content'),
      padding: const EdgeInsets.all(FidjuSpacing.xl),
      child: Column(
        mainAxisSize: MainAxisSize.min,
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: <Widget>[
          ...notices,
          if (screen == _Screen.arrival)
            ..._arrival(l10n, text, ride, offline: offline, confirmCash: expired)
          else
            ..._status(
              l10n,
              text,
              ride,
              screen,
              offline: offline,
              pastDue: state.pastDue,
              confirmCash: expired,
            ),
        ],
      ),
    );

    return PopScope(
      canPop: !state.confirmingCash,
      onPopInvokedWithResult: (bool didPop, Object? result) {
        if (!didPop) _payment.cancelCash();
      },
      child: Scaffold(
        backgroundColor: FidjuColors.white,
        body: Stack(
          children: <Widget>[
            SafeArea(
              child: Column(
                children: <Widget>[
                  if (screen == _Screen.arrival)
                    Padding(
                      padding: const EdgeInsets.all(FidjuSpacing.lg),
                      child: Align(
                        alignment: AlignmentDirectional.centerStart,
                        child: FidjuLogo(semanticLabel: l10n.appTitle, width: 140),
                      ),
                    ),
                  Expanded(child: Center(child: body)),
                ],
              ),
            ),
            if (state.confirmingCash) ...<Widget>[
              const ModalBarrier(dismissible: false, color: Color(0x80141414)),
              _ConfirmCash(
                text: text,
                onWait: _payment.cancelCash,
                onCash: () => unawaited(_payment.chooseCash()),
              ),
            ],
          ],
        ),
      ),
    );
  }

  List<Widget> _arrival(
    AppLocalizations l10n,
    TextTheme text,
    TrackedRide ride, {
    required bool offline,
    required bool confirmCash,
  }) => <Widget>[
    ArrivalHeader(ride: ride, text: text),
    const SizedBox(height: FidjuSpacing.lg),
    AmountDueCard(ride: ride, text: text),
    const SizedBox(height: FidjuSpacing.lg),
    FidjuButton(
      key: const ValueKey<String>('wave-pay'),
      label: l10n.wavePay(l10n.priceAmount(formatXofNumber(ride.amountDueXof))),
      onPressed: offline ? null : () => unawaited(_payment.pay()),
      disabledReason: offline ? l10n.waveArrivalOffline : null,
    ),
    const SizedBox(height: FidjuSpacing.md),
    _cashButton(l10n, FidjuButtonVariant.secondary, confirm: confirmCash),
    const SizedBox(height: FidjuSpacing.sm),
    _backHome(l10n),
  ];

  Widget _cashButton(
    AppLocalizations l10n,
    FidjuButtonVariant variant, {
    required bool confirm,
  }) => FidjuButton(
    key: const ValueKey<String>('wave-cash'),
    label: l10n.wavePayCash,
    variant: variant,
    onPressed: confirm ? _payment.askCash : () => unawaited(_payment.chooseCash()),
  );

  Widget _backHome(AppLocalizations l10n) => FidjuButton(
    key: const ValueKey<String>('wave-back-home'),
    label: l10n.trackingBackHome,
    variant: FidjuButtonVariant.link,
    onPressed: widget.onBackHome,
  );

  List<Widget> _status(
    AppLocalizations l10n,
    TextTheme text,
    TrackedRide ride,
    _Screen screen, {
    required bool offline,
    required bool pastDue,
    required bool confirmCash,
  }) {
    final String amount = l10n.priceAmount(formatXofNumber(ride.amountDueXof));
    final (_Mark mark, String title, String message) = switch (screen) {
      _Screen.checking => (_Mark.spinner, l10n.waveCheckingTitle, l10n.waveCheckingText),
      _Screen.readFailed => (_Mark.error, l10n.waveUnverifiedTitle, l10n.waveReadFailedText),
      _Screen.opening => (_Mark.spinner, l10n.waveOpeningTitle, l10n.waveOpeningText),
      _Screen.pending => (_Mark.spinner, l10n.wavePendingTitle, l10n.wavePendingText),
      _Screen.alreadyPending => (_Mark.spinner, l10n.wavePendingTitle, l10n.waveInProgressText),
      _Screen.pendingOffline => (
        _Mark.offline,
        l10n.waveUnverifiedTitle,
        l10n.waveUnverifiedOfflineText,
      ),
      _Screen.notOpened => (_Mark.phone, l10n.waveNotOpenedTitle, l10n.waveNotOpenedText),
      _Screen.uncertain => (_Mark.error, l10n.waveUncertainTitle, l10n.waveUncertainText),
      _Screen.providerError => (
        _Mark.error,
        l10n.waveProviderErrorTitle,
        l10n.waveProviderErrorText,
      ),
      _Screen.closed => (_Mark.info, l10n.waveClosedTitle, l10n.waveClosedText(amount)),
      _Screen.notPayable => (_Mark.info, l10n.waveNotPayableTitle, l10n.waveNotPayableText),
      _Screen.refused => (_Mark.failed, l10n.waveRefusedTitle, l10n.waveFailedText),
      _Screen.abandoned => (_Mark.failed, l10n.waveAbandonedTitle, l10n.waveFailedText),
      _Screen.deadlinePending => (
        _Mark.clock,
        l10n.waveNotReceivedTitle,
        l10n.waveDeadlinePendingText,
      ),
      _Screen.deadlineNoRequest => (
        _Mark.clock,
        l10n.waveNotReceivedTitle,
        l10n.waveDeadlineNoRequestText,
      ),
      _Screen.cash => (_Mark.cash, l10n.waveCashTitle(amount), l10n.waveCashText),
      _Screen.arrival => throw StateError('écran d\'arrivée'),
    };

    // Bouton qui a besoin du réseau.
    Widget network(
      String key,
      String label,
      Future<void> Function() action, {
      FidjuButtonVariant variant = FidjuButtonVariant.primary,
    }) => FidjuButton(
      key: ValueKey<String>(key),
      label: label,
      variant: variant,
      onPressed: offline ? null : () => unawaited(action()),
      disabledReason: offline ? l10n.waveNeedsNetwork : null,
    );
    Widget reopen(FidjuButtonVariant variant) =>
        network('wave-reopen', l10n.waveReopen, _payment.reopen, variant: variant);
    final List<Widget> payAgain = <Widget>[
      if (pastDue)
        network(
          'wave-pay',
          l10n.wavePay(amount),
          _payment.pay,
          variant: FidjuButtonVariant.secondary,
        ),
    ];

    final List<Widget> buttons = switch (screen) {
      _Screen.checking || _Screen.cash => const <Widget>[],
      _Screen.opening => <Widget>[
        FidjuButton(
          key: const ValueKey<String>('wave-opening'),
          label: l10n.waveOpeningButton,
          onPressed: null,
          disabledReason: l10n.waveCheckingText,
        ),
      ],
      _Screen.readFailed => <Widget>[
        network('wave-reload', l10n.waveResend, () => _payment.reload(check: true)),
        _cashButton(l10n, FidjuButtonVariant.link, confirm: true),
      ],
      _Screen.pending => <Widget>[
        reopen(FidjuButtonVariant.secondary),
        ...payAgain,
        _cashButton(l10n, FidjuButtonVariant.link, confirm: true),
      ],
      _Screen.alreadyPending => <Widget>[
        reopen(FidjuButtonVariant.primary),
        ...payAgain,
        _cashButton(l10n, FidjuButtonVariant.link, confirm: true),
      ],
      _Screen.pendingOffline => <Widget>[
        FidjuButton(
          key: const ValueKey<String>('wave-reopen'),
          label: l10n.waveReopen,
          variant: FidjuButtonVariant.secondary,
          onPressed: null,
          disabledReason: l10n.waveUnverifiedOfflineReason,
        ),
        _cashButton(l10n, FidjuButtonVariant.link, confirm: true),
      ],
      // La demande est en attente et a pu être validée lors d'une ouverture précédente :
      // confirmation avant les espèces (proposition 77, choix 2).
      _Screen.notOpened => <Widget>[
        reopen(FidjuButtonVariant.primary),
        _cashButton(l10n, FidjuButtonVariant.secondary, confirm: true),
      ],
      _Screen.uncertain || _Screen.providerError => <Widget>[
        network('wave-resend', l10n.waveResend, _payment.pay),
        _cashButton(l10n, FidjuButtonVariant.secondary, confirm: false),
      ],
      _Screen.closed => <Widget>[
        _cashButton(l10n, FidjuButtonVariant.primary, confirm: false),
      ],
      _Screen.notPayable => <Widget>[
        network('wave-refresh', l10n.waveRefresh, _payment.refreshRide),
      ],
      _Screen.refused || _Screen.abandoned => <Widget>[
        network('wave-retry', l10n.waveRetry, _payment.pay),
        _cashButton(l10n, FidjuButtonVariant.secondary, confirm: false),
      ],
      _Screen.deadlinePending => <Widget>[
        _cashButton(l10n, FidjuButtonVariant.primary, confirm: true),
        reopen(FidjuButtonVariant.secondary),
      ],
      _Screen.deadlineNoRequest => <Widget>[
        _cashButton(l10n, FidjuButtonVariant.primary, confirm: confirmCash),
        network(
          'wave-pay',
          l10n.wavePay(amount),
          _payment.pay,
          variant: FidjuButtonVariant.secondary,
        ),
      ],
      _Screen.arrival => const <Widget>[],
    };

    final bool withAmount =
        screen != _Screen.checking && screen != _Screen.notPayable && screen != _Screen.cash;
    return <Widget>[
      Center(child: _MarkView(mark: mark)),
      const SizedBox(height: FidjuSpacing.xl),
      Semantics(
        header: true,
        liveRegion: true,
        child: Text(title, style: text.headlineLarge, textAlign: TextAlign.center),
      ),
      const SizedBox(height: FidjuSpacing.md),
      Text(message, style: text.bodyLarge, textAlign: TextAlign.center),
      if (withAmount) ...<Widget>[
        const SizedBox(height: FidjuSpacing.lg),
        AmountDueCard(ride: ride, text: text, compact: true),
      ],
      if (screen == _Screen.cash) ...<Widget>[
        const SizedBox(height: FidjuSpacing.lg),
        Row(
          children: <Widget>[
            const _Spinner(size: 28),
            const SizedBox(width: FidjuSpacing.md),
            Expanded(child: Text(l10n.waveCashWaiting, style: text.bodyMedium)),
          ],
        ),
      ],
      for (final Widget button in buttons) ...<Widget>[
        const SizedBox(height: FidjuSpacing.md),
        button,
      ],
      // Pas de sortie pendant les deux chargements.
      if (screen != _Screen.checking && screen != _Screen.opening) ...<Widget>[
        const SizedBox(height: FidjuSpacing.md),
        _backHome(l10n),
      ],
    ];
  }
}

enum _Mark { spinner, offline, error, phone, info, failed, clock, cash }

/// Anneau de chargement : le disque noir le garde identifiable (contraste > 3).
class _Spinner extends StatelessWidget {
  const _Spinner({required this.size});

  final double size;

  @override
  Widget build(BuildContext context) => ExcludeSemantics(
    child: Container(
      padding: const EdgeInsets.all(FidjuSpacing.xs),
      decoration: const BoxDecoration(color: FidjuColors.black, shape: BoxShape.circle),
      child: SizedBox.square(
        dimension: size,
        child: const CircularProgressIndicator(
          color: FidjuColors.yellow,
          backgroundColor: FidjuColors.black,
          strokeWidth: 4,
        ),
      ),
    ),
  );
}

/// Pastille de l'état.
class _MarkView extends StatelessWidget {
  const _MarkView({required this.mark});

  final _Mark mark;

  @override
  Widget build(BuildContext context) {
    if (mark == _Mark.spinner) return const _Spinner(size: 64);
    final bool failed = mark == _Mark.failed;
    return ExcludeSemantics(
      child: Container(
        width: 80,
        height: 80,
        decoration: BoxDecoration(
          color: failed ? FidjuColors.redLight : FidjuColors.yellowLight,
          shape: BoxShape.circle,
          border: failed ? null : Border.all(color: FidjuColors.yellow, width: 2),
        ),
        child: Icon(
          switch (mark) {
            _Mark.offline => Icons.wifi_off_outlined,
            _Mark.error => Icons.error_outline,
            _Mark.phone => Icons.smartphone_outlined,
            _Mark.info => Icons.info_outline,
            _Mark.failed => Icons.close,
            _Mark.clock => Icons.schedule,
            _Mark.cash || _Mark.spinner => Icons.payments_outlined,
          },
          color: failed ? FidjuColors.red : FidjuColors.black,
          size: 36,
        ),
      ),
    );
  }
}

/// « Payer en espèces ? », demandé tant qu'une demande Wave peut être en attente.
class _ConfirmCash extends StatelessWidget {
  const _ConfirmCash({required this.text, required this.onWait, required this.onCash});

  final TextTheme text;
  final VoidCallback onWait;
  final VoidCallback onCash;

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    return SafeArea(
      child: Align(
        alignment: Alignment.bottomCenter,
        child: Padding(
          padding: const EdgeInsets.all(FidjuSpacing.lg),
          child: Semantics(
            scopesRoute: true,
            explicitChildNodes: true,
            child: Material(
              key: const ValueKey<String>('wave-confirm-cash'),
              color: FidjuColors.white,
              borderRadius: BorderRadius.circular(FidjuRadii.dialog),
              child: SingleChildScrollView(
                padding: const EdgeInsets.all(FidjuSpacing.xxl),
                child: Column(
                  mainAxisSize: MainAxisSize.min,
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: <Widget>[
                    const Center(child: _MarkView(mark: _Mark.cash)),
                    const SizedBox(height: FidjuSpacing.lg),
                    Semantics(
                      header: true,
                      child: Text(
                        l10n.waveConfirmCashTitle,
                        style: text.headlineLarge,
                        textAlign: TextAlign.center,
                      ),
                    ),
                    const SizedBox(height: FidjuSpacing.md),
                    Text(
                      l10n.waveConfirmCashText,
                      style: text.bodyLarge,
                      textAlign: TextAlign.center,
                    ),
                    const SizedBox(height: FidjuSpacing.lg),
                    FidjuButton(
                      key: const ValueKey<String>('wave-confirm-wait'),
                      label: l10n.waveConfirmCashWait,
                      onPressed: onWait,
                    ),
                    const SizedBox(height: FidjuSpacing.md),
                    FidjuButton(
                      key: const ValueKey<String>('wave-confirm-yes'),
                      label: l10n.waveConfirmCashYes,
                      variant: FidjuButtonVariant.secondary,
                      onPressed: onCash,
                    ),
                  ],
                ),
              ),
            ),
          ),
        ),
      ),
    );
  }
}
