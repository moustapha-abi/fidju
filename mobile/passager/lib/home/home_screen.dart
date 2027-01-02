import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';

import '../features/account/account_routes.dart';
import '../features/alert/alert_status_strip.dart';
import '../features/payment/arrival_widgets.dart';
import '../features/payment/unpaid_ride_controller.dart';
import '../features/ride/order/order_controller.dart';
import '../features/ride/order/order_models.dart';
import '../features/ride/tracking/tracked_ride.dart';
import '../features/ride/tracking/tracking_route.dart';
import '../features/rides/my_rides_route.dart';
import '../l10n/generated/app_localizations.dart';

/// Écran d'accueil provisoire de l'app passager.
///
/// Il sera remplacé au lot 1 par l'accueil décrit dans
/// `docs/conception/maquettes.md` (carte, « Où allez-vous ? », repères).
///
/// Tant qu'une course terminée reste à payer, il montre « Une course reste à
/// payer » à la place de son contenu (L1-PAY-02, ADR 0071, décision 1). La
/// course est lue à l'ouverture, au retour à l'accueil, au retour au premier plan
/// et au retour du réseau.
class HomeScreen extends ConsumerStatefulWidget {
  /// Crée l'écran d'accueil.
  const HomeScreen({super.key});

  @override
  ConsumerState<HomeScreen> createState() => _HomeScreenState();
}

class _HomeScreenState extends ConsumerState<HomeScreen> with WidgetsBindingObserver {
  late final UnpaidRideController _unpaid;

  @override
  void initState() {
    super.initState();
    _unpaid = ref.read(unpaidRideProvider.notifier);
    WidgetsBinding.instance.addObserver(this);
    // Un fournisseur ne se modifie pas pendant la construction.
    unawaited(
      Future<void>.microtask(() {
        if (mounted) _unpaid.show();
      }),
    );
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    switch (state) {
      case AppLifecycleState.resumed:
        _unpaid.show();
      case AppLifecycleState.hidden || AppLifecycleState.paused || AppLifecycleState.detached:
        _unpaid.hide();
      case AppLifecycleState.inactive:
        break;
    }
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    _unpaid.hide();
    super.dispose();
  }

  /// Entrées de l'accueil : « Mes courses », avec ou sans compte (L1-PAY-04), puis le compte
  /// d'un passager connecté (L1-ACC-03).
  Widget _entries(AppLocalizations l10n) => Consumer(
    builder: (BuildContext context, WidgetRef ref, Widget? child) {
      final bool signedIn = ref.watch(
        sessionControllerProvider.select(
          (AsyncValue<SessionState> s) => s.value is SessionSignedIn,
        ),
      );
      return Padding(
        padding: const EdgeInsets.only(top: FidjuSpacing.xxl),
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: <Widget>[
            FidjuButton(
              key: const ValueKey<String>('my-rides-open'),
              label: l10n.myRidesTitle,
              icon: Icons.receipt_long_outlined,
              variant: FidjuButtonVariant.secondary,
              onPressed: () => context.push(myRidesRoutePath),
            ),
            if (signedIn) ...<Widget>[
              const SizedBox(height: FidjuSpacing.md),
              FidjuButton(
                key: const ValueKey<String>('account-open'),
                label: l10n.accountTitle,
                icon: Icons.person_outline,
                variant: FidjuButtonVariant.secondary,
                onPressed: () => context.push(accountRoutePath),
              ),
            ],
          ],
        ),
      );
    },
  );

  Widget _unpaidHome(
    BuildContext context,
    AppLocalizations l10n,
    PlacedRide ride, {
    required bool offline,
  }) {
    final TextTheme text = FidjuTypography.of(context);
    return Scaffold(
      backgroundColor: FidjuColors.white,
      body: SafeArea(
        child: Column(
          children: <Widget>[
            Padding(
              padding: const EdgeInsets.all(FidjuSpacing.lg),
              child: Align(
                alignment: AlignmentDirectional.centerStart,
                child: FidjuLogo(semanticLabel: l10n.appTitle, width: 140),
              ),
            ),
            Expanded(
              child: Align(
                alignment: Alignment.bottomCenter,
                child: SingleChildScrollView(
                  key: const ValueKey<String>('unpaid-ride'),
                  padding: const EdgeInsets.all(FidjuSpacing.xl),
                  child: Column(
                    mainAxisSize: MainAxisSize.min,
                    crossAxisAlignment: CrossAxisAlignment.stretch,
                    children: <Widget>[
                      // Alerte gardée, envoyée plus tard ou non envoyée (L1-SAF-01).
                      const AlertNotice(rideId: null),
                      if (offline) ...<Widget>[
                        OfflineBanner(message: l10n.waveOfflineBanner),
                        const SizedBox(height: FidjuSpacing.lg),
                      ],
                      Semantics(
                        header: true,
                        liveRegion: true,
                        child: Text(l10n.unpaidRideTitle, style: text.headlineLarge),
                      ),
                      const SizedBox(height: FidjuSpacing.md),
                      Text(l10n.unpaidRideText, style: text.bodyLarge),
                      const SizedBox(height: FidjuSpacing.lg),
                      AmountDueCard(
                        ride: TrackedRide.fromPlaced(ride),
                        text: text,
                        showDestination: true,
                      ),
                      const SizedBox(height: FidjuSpacing.lg),
                      FidjuButton(
                        key: const ValueKey<String>('unpaid-ride-pay'),
                        label: l10n.unpaidRidePay,
                        onPressed: () {
                          if (ref.read(orderProvider.notifier).showUnpaidRide(ride)) {
                            context.go(trackingRoutePath);
                          }
                        },
                      ),
                      _entries(l10n),
                    ],
                  ),
                ),
              ),
            ),
          ],
        ),
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final UnpaidRideState unpaid = ref.watch(unpaidRideProvider);
    final PlacedRide? due = unpaid.ride;
    if (due != null) return _unpaidHome(context, l10n, due, offline: unpaid.offline);
    final TextTheme textTheme = Theme.of(context).textTheme;

    return Scaffold(
      backgroundColor: FidjuColors.yellow,
      body: SafeArea(
        child: Center(
          child: SingleChildScrollView(
            padding: const EdgeInsets.all(24),
            child: Column(
              mainAxisSize: MainAxisSize.min,
              children: <Widget>[
                // Alerte gardée, envoyée plus tard ou non envoyée (L1-SAF-01).
                const AlertNotice(rideId: null),
                Semantics(
                  header: true,
                  child: FidjuLogo(
                    variant: FidjuLogoVariant.complete,
                    semanticLabel: l10n.homeLogoLabel,
                  ),
                ),
                const SizedBox(height: 12),
                Text(
                  l10n.homeTagline,
                  textAlign: TextAlign.center,
                  style: textTheme.titleLarge?.copyWith(color: FidjuColors.black),
                ),
                const SizedBox(height: 32),
                DecoratedBox(
                  decoration: BoxDecoration(
                    color: FidjuColors.green,
                    borderRadius: BorderRadius.circular(18),
                  ),
                  child: Padding(
                    padding: const EdgeInsets.symmetric(horizontal: 20, vertical: 12),
                    child: Text(
                      l10n.homeStatus,
                      textAlign: TextAlign.center,
                      style: textTheme.titleMedium?.copyWith(
                        color: FidjuColors.white,
                        fontWeight: FontWeight.w600,
                      ),
                    ),
                  ),
                ),
                _entries(l10n),
                const SizedBox(height: 24),
                Text(
                  l10n.currentLanguage,
                  textAlign: TextAlign.center,
                  style: textTheme.bodyLarge?.copyWith(color: FidjuColors.black),
                ),
              ],
            ),
          ),
        ),
      ),
    );
  }
}
