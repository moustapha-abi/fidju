import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';

import '../../l10n/generated/app_localizations.dart';
import '../auth/return_location.dart';
import '../receipt/receipt_screen.dart';
import '../ride/destination/destination_screen.dart';
import '../ride/order/order_controller.dart';
import '../ride/order/order_models.dart';
import '../ride/price/xof_format.dart';
import '../ride/tracking/tracking_route.dart';
import 'my_rides_controller.dart';
import 'my_rides_gateway.dart';
import 'my_rides_models.dart';
import 'my_rides_route.dart';

/// « Mes courses » (L1-PAY-04, proposition 79 du design) : les courses du passager, de la plus
/// récente à la plus ancienne, et l'accès au reçu d'une course payée.
class MyRidesScreen extends ConsumerStatefulWidget {
  const MyRidesScreen({super.key});

  @override
  ConsumerState<MyRidesScreen> createState() => _MyRidesScreenState();
}

class _MyRidesScreenState extends ConsumerState<MyRidesScreen> with WidgetsBindingObserver {
  late final MyRidesController _controller;

  @override
  void initState() {
    super.initState();
    _controller = ref.read(myRidesProvider.notifier);
    WidgetsBinding.instance.addObserver(this);
    // Un fournisseur ne se modifie pas pendant la construction.
    unawaited(
      Future<void>.microtask(() {
        if (mounted) _controller.show();
      }),
    );
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    switch (state) {
      case AppLifecycleState.resumed:
        _controller.show();
      case AppLifecycleState.hidden || AppLifecycleState.paused || AppLifecycleState.detached:
        _controller.hide();
      case AppLifecycleState.inactive:
        break;
    }
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    _controller.hide();
    super.dispose();
  }

  void _back() {
    final GoRouter router = GoRouter.of(context);
    // Après la connexion, la liste est seule dans la pile : « Retour » ramène à l'accueil.
    if (router.canPop()) {
      router.pop();
    } else {
      router.go('/');
    }
  }

  void _open(MyRide ride) {
    if (ride.hasReceipt) {
      openReceiptScreen(context, ride.id);
      return;
    }
    final PlacedRide? open = ride.openRide;
    if (open != null && ref.read(orderProvider.notifier).showUnpaidRide(open)) {
      context.go(trackingRoutePath);
    }
  }

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final TextTheme text = FidjuTypography.of(context);
    // Session rouverte sur cet écran : la liste est lue pour ce compte.
    ref.listen<String?>(sessionControllerProvider.select(myRidesUserId), (
      String? previous,
      String? next,
    ) {
      if (next != null) unawaited(Future<void>.microtask(_controller.load));
    });
    final SessionState? session = ref.watch(sessionControllerProvider).value;
    final MyRidesState state = ref.watch(myRidesProvider);

    final Widget header = Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: <Widget>[
        Wrap(
          alignment: WrapAlignment.spaceBetween,
          crossAxisAlignment: WrapCrossAlignment.center,
          spacing: FidjuSpacing.md,
          runSpacing: FidjuSpacing.sm,
          children: <Widget>[
            TextButton.icon(
              key: const ValueKey<String>('my-rides-back'),
              onPressed: _back,
              style: TextButton.styleFrom(
                foregroundColor: FidjuColors.black,
                minimumSize: const Size(48, 48),
                side: const BorderSide(color: FidjuColors.gray200, width: 1.5),
                shape: const StadiumBorder(),
                textStyle: text.bodyMedium!.copyWith(fontWeight: FontWeight.w700),
              ),
              icon: const ExcludeSemantics(child: Icon(Icons.arrow_back, size: 22)),
              label: Text(l10n.myRidesBack),
            ),
            FidjuLogo(semanticLabel: l10n.appTitle, width: 140),
          ],
        ),
        const SizedBox(height: FidjuSpacing.md),
        Semantics(header: true, child: Text(l10n.myRidesTitle, style: text.headlineLarge)),
        const SizedBox(height: FidjuSpacing.md),
      ],
    );

    return Scaffold(
      backgroundColor: FidjuColors.white,
      body: SafeArea(
        child: CustomScrollView(
          key: const ValueKey<String>('my-rides-scroll'),
          slivers: <Widget>[
            SliverPadding(
              padding: const EdgeInsets.fromLTRB(
                FidjuSpacing.lg,
                FidjuSpacing.sm,
                FidjuSpacing.lg,
                0,
              ),
              sliver: SliverToBoxAdapter(child: header),
            ),
            ..._body(l10n, session, state),
          ],
        ),
      ),
    );
  }

  List<Widget> _body(
    AppLocalizations l10n,
    SessionState? session,
    MyRidesState state,
  ) {
    const EdgeInsets padding = EdgeInsets.fromLTRB(
      FidjuSpacing.lg,
      0,
      FidjuSpacing.lg,
      FidjuSpacing.lg,
    );
    Widget fixed(List<Widget> children) => SliverPadding(
      padding: padding,
      sliver: SliverToBoxAdapter(
        child: Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: children),
      ),
    );
    Widget centered(Widget child) => SliverPadding(
      padding: padding,
      sliver: SliverFillRemaining(hasScrollBody: false, child: Center(child: child)),
    );
    final Widget refused = fixed(<Widget>[
      StatusBanner(
        key: const ValueKey<String>('my-rides-forbidden'),
        message: l10n.myRidesForbidden,
        variant: StatusBannerVariant.error,
      ),
    ]);
    Widget signIn(String message, String key) => centered(
      _EmptyState(
        key: ValueKey<String>(key),
        icon: Icons.person_outline,
        message: message,
        action: FidjuButton(
          key: const ValueKey<String>('my-rides-sign-in'),
          label: l10n.myRidesSignIn,
          icon: Icons.sms_outlined,
          onPressed: () => pushLogin(context, returnTo: myRidesRoutePath),
        ),
      ),
    );

    // Sans session, aucune course n'est affichée.
    if (session is SessionExpired) {
      if (session.reason == SessionEndReason.accountDisabled) return <Widget>[refused];
      return <Widget>[signIn(l10n.myRidesSessionEnded, 'my-rides-session')];
    }
    if (session is! SessionSignedIn) {
      return <Widget>[signIn(l10n.myRidesSignedOut, 'my-rides-visitor')];
    }

    final bool current = state.ownerId == session.userId;
    final List<MyRide>? rides = current ? state.rides : null;
    final MyRidesFailure? failure = current ? state.failure : null;
    final bool offline = current && state.offline;

    if (failure == MyRidesFailure.forbidden) return <Widget>[refused];
    if (failure == MyRidesFailure.session) {
      return <Widget>[signIn(l10n.myRidesSessionEnded, 'my-rides-session')];
    }

    Widget retry({required bool primary}) => FidjuButton(
      key: const ValueKey<String>('my-rides-retry'),
      label: l10n.myRidesRetry,
      icon: Icons.refresh,
      variant: primary ? FidjuButtonVariant.primary : FidjuButtonVariant.secondary,
      onPressed: () => unawaited(_controller.load()),
    );

    if (rides == null) {
      if (offline || failure != null) {
        return <Widget>[
          fixed(<Widget>[
            if (offline)
              OfflineBanner(
                key: const ValueKey<String>('my-rides-offline'),
                message: l10n.myRidesOffline,
              )
            else
              StatusBanner(
                key: const ValueKey<String>('my-rides-error'),
                message: l10n.myRidesUnavailable,
                variant: StatusBannerVariant.error,
              ),
            const SizedBox(height: FidjuSpacing.md),
            retry(primary: true),
          ]),
        ];
      }
      return <Widget>[
        centered(
          LoadingState(
            key: const ValueKey<String>('my-rides-loading'),
            message: l10n.myRidesLoading,
          ),
        ),
      ];
    }

    final List<Widget> banner = <Widget>[
      if (offline || failure != null) ...<Widget>[
        if (offline)
          OfflineBanner(
            key: const ValueKey<String>('my-rides-offline-kept'),
            message: l10n.myRidesOfflineKept,
          )
        else
          StatusBanner(
            key: const ValueKey<String>('my-rides-stale'),
            message: l10n.myRidesStale,
            variant: StatusBannerVariant.warning,
          ),
        const SizedBox(height: FidjuSpacing.smPlus),
        retry(primary: false),
        const SizedBox(height: FidjuSpacing.smPlus),
      ],
    ];

    if (rides.isEmpty && state.nextCursor == null) {
      return <Widget>[
        if (banner.isNotEmpty) fixed(banner),
        centered(
          _EmptyState(
            key: const ValueKey<String>('my-rides-empty'),
            icon: Icons.receipt_long_outlined,
            title: l10n.myRidesEmptyTitle,
            message: l10n.myRidesEmptyText,
            action: FidjuButton(
              key: const ValueKey<String>('my-rides-order'),
              label: l10n.myRidesOrder,
              icon: Icons.electric_rickshaw_outlined,
              onPressed: () => context.push(destinationRoutePath),
            ),
          ),
        ),
      ];
    }

    return <Widget>[
      fixed(<Widget>[
        ...banner,
        for (final MyRide ride in rides) ...<Widget>[
          _RideCard(
            key: ValueKey<String>('my-ride-${ride.id}'),
            ride: ride,
            onTap: ride.hasReceipt || ride.openRide != null ? () => _open(ride) : null,
          ),
          const SizedBox(height: FidjuSpacing.smPlus),
        ],
        if (state.nextCursor != null) ..._more(l10n, state, offline: offline),
      ]),
    ];
  }

  /// Courses plus anciennes : bouton, chargement, échec ou raison sans réseau.
  List<Widget> _more(
    AppLocalizations l10n,
    MyRidesState state, {
    required bool offline,
  }) {
    const Key moreKey = ValueKey<String>('my-rides-more');
    if (offline) {
      return <Widget>[
        FidjuButton(
          key: moreKey,
          label: l10n.myRidesMore,
          variant: FidjuButtonVariant.secondary,
          disabledReason: l10n.myRidesMoreOffline,
          onPressed: null,
        ),
      ];
    }
    if (state.loadingMore) {
      return <Widget>[
        LoadingState(
          key: const ValueKey<String>('my-rides-more-loading'),
          message: l10n.myRidesMoreLoading,
        ),
      ];
    }
    if (state.moreFailed) {
      return <Widget>[
        StatusBanner(
          key: const ValueKey<String>('my-rides-more-error'),
          message: l10n.myRidesMoreFailed,
          variant: StatusBannerVariant.error,
        ),
        const SizedBox(height: FidjuSpacing.smPlus),
        FidjuButton(
          key: moreKey,
          label: l10n.myRidesRetry,
          icon: Icons.refresh,
          variant: FidjuButtonVariant.secondary,
          onPressed: () => unawaited(_controller.loadMore()),
        ),
      ];
    }
    return <Widget>[
      FidjuButton(
        key: moreKey,
        label: l10n.myRidesMore,
        variant: FidjuButtonVariant.secondary,
        onPressed: () => unawaited(_controller.loadMore()),
      ),
    ];
  }
}

/// État sans course : pictogramme, titre éventuel, texte et action.
class _EmptyState extends StatelessWidget {
  const _EmptyState({
    super.key,
    required this.icon,
    required this.message,
    required this.action,
    this.title,
  });

  final IconData icon;
  final String? title;
  final String message;
  final Widget action;

  @override
  Widget build(BuildContext context) {
    final TextTheme text = FidjuTypography.of(context);
    final String? heading = title;
    return Column(
      mainAxisSize: MainAxisSize.min,
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: <Widget>[
        Center(
          child: ExcludeSemantics(
            child: Container(
              padding: const EdgeInsets.all(FidjuSpacing.lg),
              decoration: BoxDecoration(
                color: FidjuColors.yellowLight,
                shape: BoxShape.circle,
                border: Border.all(color: FidjuColors.yellow, width: 2),
              ),
              child: Icon(icon, size: 30, color: FidjuColors.black),
            ),
          ),
        ),
        const SizedBox(height: FidjuSpacing.mdPlus),
        if (heading != null) ...<Widget>[
          Semantics(
            header: true,
            child: Text(heading, textAlign: TextAlign.center, style: text.titleLarge),
          ),
          const SizedBox(height: FidjuSpacing.mdPlus),
        ],
        Text(message, textAlign: TextAlign.center, style: text.bodyLarge),
        const SizedBox(height: FidjuSpacing.mdPlus),
        action,
      ],
    );
  }
}

/// Une course. La carte entière est le bouton quand une action existe, lue d'un seul tenant.
class _RideCard extends StatelessWidget {
  const _RideCard({super.key, required this.ride, required this.onTap});

  final MyRide ride;
  final VoidCallback? onTap;

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final TextTheme text = FidjuTypography.of(context);
    final MyRidePlace? pickup = ride.pickup;
    final MyRidePlace? dropoff = ride.dropoff;
    final int? price = ride.paidPriceXof;
    final String? note = switch (ride.cancelledBy) {
      MyRideCanceller.passenger => l10n.myRidesCancelledByYou,
      MyRideCanceller.driver => l10n.trackingCancelledByDriver,
      MyRideCanceller.operator => l10n.trackingCancelledByOperator,
      null => null,
    };
    final String? action = onTap == null
        ? null
        : ride.hasReceipt
        ? l10n.myRidesSeeReceipt
        : ride.status == MyRideStatus.unpaid
        ? l10n.unpaidRidePay
        : l10n.myRidesSeeRide;
    final BorderRadius radius = BorderRadius.circular(FidjuRadii.button);

    final Widget content = Padding(
      padding: const EdgeInsets.symmetric(
        horizontal: FidjuSpacing.mdPlus,
        vertical: FidjuSpacing.md,
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: <Widget>[
          Wrap(
            alignment: WrapAlignment.spaceBetween,
            crossAxisAlignment: WrapCrossAlignment.center,
            spacing: FidjuSpacing.smPlus,
            runSpacing: FidjuSpacing.xs,
            children: <Widget>[
              Text(
                DakarTime.formatDateTime(ride.createdAt),
                style: text.labelMedium!.copyWith(color: FidjuColors.gray600),
              ),
              _StatusBadge(status: ride.status),
            ],
          ),
          const SizedBox(height: FidjuSpacing.sm),
          if (ride.anonymized)
            Row(
              children: <Widget>[
                const ExcludeSemantics(
                  child: Icon(Icons.info_outline, size: 18, color: FidjuColors.gray600),
                ),
                const SizedBox(width: FidjuSpacing.sm),
                Expanded(
                  child: Text(
                    l10n.myRidesPlacesErased,
                    style: text.bodyMedium!.copyWith(color: FidjuColors.gray600),
                  ),
                ),
              ],
            )
          else ...<Widget>[
            if (pickup != null)
              _PlaceLine(
                label: pickup.label ?? l10n.myRidesPointOnMap,
                semanticsLabel: l10n.myRidesPickup(pickup.label ?? l10n.myRidesPointOnMap),
                arrival: false,
              ),
            if (dropoff != null)
              _PlaceLine(
                label: dropoff.label ?? l10n.myRidesPointOnMap,
                semanticsLabel: l10n.myRidesDropoff(dropoff.label ?? l10n.myRidesPointOnMap),
                arrival: true,
              ),
          ],
          if (note != null) ...<Widget>[
            const SizedBox(height: FidjuSpacing.xs),
            Text(note, style: text.bodyMedium),
          ],
          if (action != null) ...<Widget>[
            const SizedBox(height: FidjuSpacing.sm),
            Wrap(
              alignment: WrapAlignment.spaceBetween,
              crossAxisAlignment: WrapCrossAlignment.center,
              spacing: FidjuSpacing.smPlus,
              children: <Widget>[
                if (price != null)
                  Text(l10n.priceAmount(formatXofNumber(price)), style: text.titleLarge)
                else
                  const SizedBox.shrink(),
                Row(
                  mainAxisSize: MainAxisSize.min,
                  children: <Widget>[
                    Flexible(
                      child: Text(
                        action,
                        style: text.bodyMedium!.copyWith(fontWeight: FontWeight.w700),
                      ),
                    ),
                    const ExcludeSemantics(child: Icon(Icons.chevron_right, size: 20)),
                  ],
                ),
              ],
            ),
          ],
        ],
      ),
    );

    return MergeSemantics(
      child: Semantics(
        button: onTap != null,
        child: Material(
          color: FidjuColors.white,
          shape: RoundedRectangleBorder(
            borderRadius: radius,
            side: const BorderSide(color: FidjuColors.gray200, width: 1.5),
          ),
          child: InkWell(onTap: onTap, borderRadius: radius, child: content),
        ),
      ),
    );
  }
}

/// Départ (rond) ou arrivée (carré). Le repère n'est que visuel : le lecteur d'écran entend
/// « Départ » ou « Arrivée ».
class _PlaceLine extends StatelessWidget {
  const _PlaceLine({
    required this.label,
    required this.semanticsLabel,
    required this.arrival,
  });

  final String label;
  final String semanticsLabel;
  final bool arrival;

  @override
  Widget build(BuildContext context) => Padding(
    padding: const EdgeInsets.only(top: FidjuSpacing.xs),
    child: Row(
      children: <Widget>[
        ExcludeSemantics(
          child: Container(
            width: 10,
            height: 10,
            decoration: BoxDecoration(
              color: arrival ? FidjuColors.black : FidjuColors.white,
              shape: arrival ? BoxShape.rectangle : BoxShape.circle,
              border: Border.all(color: FidjuColors.black, width: 2.5),
            ),
          ),
        ),
        const SizedBox(width: FidjuSpacing.smPlus),
        Expanded(
          child: Text(
            label,
            semanticsLabel: semanticsLabel,
            style: FidjuTypography.of(context).bodyMedium!.copyWith(fontWeight: FontWeight.w600),
          ),
        ),
      ],
    ),
  );
}

/// Badge de statut : le statut est toujours écrit, la couleur ne porte rien seule.
class _StatusBadge extends StatelessWidget {
  const _StatusBadge({required this.status});

  final MyRideStatus status;

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    const (Color, Color) dark = (FidjuColors.black, FidjuColors.white);
    const (Color, Color) grey = (FidjuColors.gray200, FidjuColors.black);
    final (String label, (Color background, Color foreground)) = switch (status) {
      MyRideStatus.searching => (l10n.myRidesStatusSearching, dark),
      MyRideStatus.accepted => (l10n.myRidesStatusAccepted, dark),
      MyRideStatus.arrived => (l10n.myRidesStatusArrived, dark),
      MyRideStatus.inProgress => (l10n.myRidesStatusInProgress, dark),
      MyRideStatus.unpaid => (
        l10n.myRidesStatusUnpaid,
        (FidjuColors.yellowLight, FidjuColors.black),
      ),
      MyRideStatus.paid => (l10n.myRidesStatusPaid, (FidjuColors.greenLight, FidjuColors.green)),
      MyRideStatus.refunded => (l10n.myRidesStatusRefunded, grey),
      MyRideStatus.cancelled => (l10n.myRidesStatusCancelled, grey),
      MyRideStatus.unknown => (l10n.myRidesStatusUnknown, grey),
    };
    return DecoratedBox(
      decoration: BoxDecoration(
        color: background,
        borderRadius: BorderRadius.circular(FidjuRadii.small),
      ),
      child: Padding(
        padding: const EdgeInsets.symmetric(
          horizontal: FidjuSpacing.smPlus,
          vertical: FidjuSpacing.xs,
        ),
        child: Text(
          label,
          style: FidjuTypography.of(context).labelMedium!.copyWith(color: foreground),
        ),
      ),
    );
  }
}
