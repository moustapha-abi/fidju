import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';

import '../../../l10n/generated/app_localizations.dart';
import '../../alert/alert_controller.dart';
import '../../alert/alert_flow.dart';
import '../../alert/alert_state.dart';
import '../../alert/alert_status_strip.dart';
import '../../auth/return_location.dart';
import '../../cancel/cancel_route.dart';
import '../../rating/rate_controller.dart';
import '../../rating/rate_state.dart';
import '../../rating/rate_view.dart';
import '../../receipt/receipt_screen.dart';
import '../../share/share_route.dart';
import '../order/order_controller.dart';
import '../price/price_providers.dart';
import '../price/xof_format.dart';
import 'driver_position.dart';
import 'ride_summary.dart';
import 'ride_tracking.dart';
import 'tracked_ride.dart';
import 'tracking_map.dart';
import 'tracking_route.dart';

/// Suivi de la course, troisième écran du parcours (destination, prix et
/// paiement, suivi). Il montre l'étape de la course commandée ou retrouvée :
///
/// - `DEMANDEE`, `RECHERCHE` : « Recherche d'un chauffeur… » (maquette
///   `p_recherche`) ;
/// - `DISPATCH_OPERATEUR` : « Tous les tricycles sont occupés », un opérateur
///   attribue la course (maquette `p_aucun`, sans le bouton « Appeler FIDJU »
///   tant qu'aucun numéro n'est servi à l'app) ;
/// - `ACCEPTEE`, `SUR_PLACE`, `EN_COURSE` : étapes Acceptée, Sur place, En course
///   et carte du chauffeur (maquette `p_suivi`), avec le bouton Alerte (ADR 0024) ;
/// - `TERMINEE` : arrivée et montant dû (maquette `p_arrivee`) ;
/// - `PAYEE` : « Course payée » et la note de la course (L1-SAF-02, `RateRideView`, maquette
///   `p_payee`), avec l'accès au reçu (L1-PAY-04, `ReceiptScreen`) ;
/// - `ANNULEE` : message de fin (maquette `p_annulee`).
///
/// L'annulation est offerte avant la prise en charge (L1-RID-04, ADR 0084) :
/// « Annuler la demande » en recherche et en attente de l'opérateur, lien « Annuler » en
/// `ACCEPTEE` et `SUR_PLACE`, rien en `EN_COURSE` et après.
///
/// De `ACCEPTEE` à `EN_COURSE`, la carte montre le tricycle et son repère dès qu'une position
/// arrive, et le bandeau de `ACCEPTEE` dit le temps d'arrivée en minutes quand le cœur le sert
/// (L1-RID-04, `docs/api/websocket.md`, section 3.5). « Partager mon trajet » est à côté
/// d'« Alerte » ([openShare]). L'appel et le paiement Wave sont d'autres stories : aucun bouton
/// ne les promet d'ici là. Sans réseau, l'écran garde le dernier état connu et le dit par un
/// bandeau.
///
/// De `ACCEPTEE` à `EN_COURSE`, dès qu'un bandeau est affiché (réseau, session, compte ou
/// alerte, [AlertNotice]), le bouton Alerte est épinglé sous la zone défilante, avec ou sans
/// carte : sinon le bandeau le pousserait sous le pli.
class SearchingScreen extends ConsumerStatefulWidget {
  /// Crée l'écran.
  const SearchingScreen({super.key});

  @override
  ConsumerState<SearchingScreen> createState() => _SearchingScreenState();
}

class _SearchingScreenState extends ConsumerState<SearchingScreen> with WidgetsBindingObserver {
  late final RideTrackingController _tracking;

  /// L'app n'est plus au premier plan (`inactive`, `hidden`, `paused`) : la carte et la
  /// position sont retirées de l'écran, pour que l'image gardée par le système (aperçu des
  /// apps récentes) n'en montre aucune.
  bool _leftForeground = false;

  @override
  void initState() {
    super.initState();
    // La relecture et le direct vivent autant que l'écran : aucun minuteur ni
    // connexion ne lui survit.
    _tracking = ref.read(rideTrackingProvider.notifier);
    WidgetsBinding.instance.addObserver(this);
    _tracking.start();
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    // Arrière-plan : relecture suspendue et direct fermé. Premier plan : reprise,
    // relecture immédiate. `inactive` (volet, appel, aperçu des apps récentes) est passager :
    // le direct continue, mais la carte et la position ne sont plus dessinées.
    switch (state) {
      case AppLifecycleState.resumed:
        _setLeftForeground(false);
        _tracking.resume();
      case AppLifecycleState.inactive:
        _setLeftForeground(true);
      case AppLifecycleState.hidden ||
          AppLifecycleState.paused ||
          AppLifecycleState.detached:
        _setLeftForeground(true);
        _tracking.pause();
    }
  }

  void _setLeftForeground(bool value) {
    if (_leftForeground == value || !mounted) return;
    setState(() => _leftForeground = value);
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    _tracking.stop();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final TextTheme text = FidjuTypography.of(context);
    final TrackingState tracking = ref.watch(rideTrackingProvider);
    final TrackedRide? ride = tracking.ride;

    void backHome() {
      // L'adresse change d'abord : l'écran ne passe pas par « Aucune course en cours ».
      GoRouter.maybeOf(context)?.go('/');
      ref.read(orderProvider.notifier).finish();
    }

    // « Course payée » : écran de la note (maquette `p_payee`, L1-SAF-02), sans logo.
    // Session terminée pendant la note : le suivi est vide, mais le passager lit encore que sa
    // note n'a pas été enregistrée.
    final bool sessionEndedOnRating = ref.watch(
      rateRideProvider.select(
        (RateState s) => s.rideId != null && s.phase == RatePhase.refused,
      ),
    );
    if (sessionEndedOnRating ||
        (ride != null &&
            ride.stage == TrackingStage.paid &&
            tracking.issue != TrackingIssue.notFound)) {
      return RateRideView(
        key: const ValueKey<String>('tracking-paid'),
        onBackHome: backHome,
        receiptLink: ride == null ? null : ReceiptLink(rideId: ride.id),
      );
    }

    final bool pinAlert =
        ride != null &&
        ride.hasDriverPosition &&
        tracking.issue != TrackingIssue.notFound &&
        (tracking.issue != null ||
            ref.watch(
              alertControllerProvider.select(
                (AlertState s) => s.showsNotice && s.rideId == ride.id,
              ),
            ));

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
            if (tracking.issue != null && tracking.issue != TrackingIssue.notFound)
              Padding(
                padding: const EdgeInsets.fromLTRB(
                  FidjuSpacing.lg,
                  0,
                  FidjuSpacing.lg,
                  FidjuSpacing.sm,
                ),
                child: _IssueBanner(
                  issue: tracking.issue!,
                  onLogin: () => pushLogin(context, returnTo: trackingRoutePath),
                  onBackHome: backHome,
                ),
              ),
            Expanded(
              child: Align(
                // Le suivi (de ACCEPTEE à EN_COURSE) commence sous le logo : centré, il laisserait un
                // grand vide au-dessus du bandeau quand la page tient dans l'écran.
                alignment: ride != null &&
                        ride.hasDriverPosition &&
                        tracking.issue != TrackingIssue.notFound
                    ? Alignment.topCenter
                    : Alignment.center,
                child: SingleChildScrollView(
                  key: const ValueKey<String>('tracking-content'),
                  padding: const EdgeInsets.fromLTRB(
                    FidjuSpacing.xl,
                    FidjuSpacing.sm,
                    FidjuSpacing.xl,
                    FidjuSpacing.xl,
                  ),
                  child: Column(
                    mainAxisSize: MainAxisSize.min,
                    crossAxisAlignment: CrossAxisAlignment.stretch,
                    children: <Widget>[
                      // État de l'alerte gardée, envoyée plus tard ou refusée (L1-SAF-01).
                      // Sans course (session perdue), l'alerte en attente se lit encore.
                      AlertNotice(
                        rideId: ride?.id,
                        canResend:
                            ride != null &&
                            tracking.issue != TrackingIssue.notFound &&
                            (ride.stage == TrackingStage.accepted ||
                                ride.stage == TrackingStage.arrived ||
                                ride.stage == TrackingStage.inProgress),
                      ),
                      ride == null
                          ? _NoRide(
                              text: text,
                              // Le bandeau de fin de session porte déjà son action.
                              showBackHome:
                                  tracking.issue != TrackingIssue.sessionExpired &&
                                  tracking.issue != TrackingIssue.accountDisabled,
                            )
                          : (tracking.issue == TrackingIssue.notFound
                                ? _Closed(
                                    key: const ValueKey<String>('tracking-not-found'),
                                    icon: Icons.search_off,
                                    iconColor: FidjuColors.gray600,
                                    title: l10n.trackingNotFoundTitle,
                                    message: l10n.trackingNotFoundText,
                                    text: text,
                                    onBackHome: backHome,
                                  )
                                : _Body(
                                    ride: ride,
                                    text: text,
                                    onBackHome: backHome,
                                    // Hors du premier plan, aucun widget ne garde de coordonnée.
                                    position: _leftForeground ? null : tracking.position,
                                    positionLive: tracking.positionLive,
                                    positionStale: tracking.positionStale,
                                    hiddenPosition: _leftForeground
                                        ? HiddenPosition.of(
                                            l10n,
                                            tracking.position,
                                            live: tracking.positionLive,
                                            stale: tracking.positionStale,
                                          )
                                        : null,
                                    positionUnavailable: tracking.positionUnavailable,
                                    alertPinned: pinAlert,
                                  )),
                    ],
                  ),
                ),
              ),
            ),
            if (pinAlert)
              Padding(
                padding: const EdgeInsets.fromLTRB(
                  FidjuSpacing.xl,
                  FidjuSpacing.sm,
                  FidjuSpacing.xl,
                  FidjuSpacing.lg,
                ),
                child: SizedBox(
                  width: double.infinity,
                  // Texte très agrandi : « Alerte » seule reste épinglée, le partage défile.
                  child: _stacksActions(context)
                      ? _AlertButton(rideId: ride.id)
                      : _RideActions(rideId: ride.id),
                ),
              ),
          ],
        ),
      ),
    );
  }
}

/// Bandeau du problème de la dernière relecture : « Pas de connexion » seulement
/// sans réseau ; les autres causes ont leur propre message.
class _IssueBanner extends StatelessWidget {
  const _IssueBanner({required this.issue, required this.onLogin, required this.onBackHome});

  final TrackingIssue issue;

  /// Ouvre la connexion, qui ramène au suivi.
  final VoidCallback onLogin;
  final VoidCallback onBackHome;

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    return switch (issue) {
      TrackingIssue.offline => OfflineBanner(
        key: const ValueKey<String>('tracking-offline'),
        message: l10n.trackingOffline,
      ),
      TrackingIssue.unavailable => StatusBanner(
        key: const ValueKey<String>('tracking-unavailable'),
        message: l10n.trackingUnavailable,
        variant: StatusBannerVariant.warning,
      ),
      TrackingIssue.sessionExpired => Column(
        key: const ValueKey<String>('tracking-session-expired'),
        mainAxisSize: MainAxisSize.min,
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: <Widget>[
          StatusBanner(
            message: l10n.trackingSessionExpired,
            variant: StatusBannerVariant.warning,
          ),
          const SizedBox(height: FidjuSpacing.sm),
          FidjuButton(
            label: l10n.priceOrderLogin,
            icon: Icons.login,
            onPressed: onLogin,
          ),
        ],
      ),
      TrackingIssue.accountDisabled => Column(
        key: const ValueKey<String>('tracking-account-disabled'),
        mainAxisSize: MainAxisSize.min,
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: <Widget>[
          StatusBanner(
            message: l10n.trackingAccountDisabled,
            variant: StatusBannerVariant.error,
          ),
          const SizedBox(height: FidjuSpacing.sm),
          FidjuButton(
            label: l10n.trackingBackHome,
            icon: Icons.home_outlined,
            variant: FidjuButtonVariant.secondary,
            onPressed: onBackHome,
          ),
        ],
      ),
      TrackingIssue.notFound => const SizedBox.shrink(),
    };
  }
}

class _Body extends StatelessWidget {
  const _Body({
    required this.ride,
    required this.text,
    required this.onBackHome,
    required this.position,
    required this.positionLive,
    required this.positionStale,
    required this.hiddenPosition,
    required this.positionUnavailable,
    required this.alertPinned,
  });

  final TrackedRide ride;
  final TextTheme text;
  final VoidCallback onBackHome;
  final DriverPosition? position;
  final bool positionLive;
  final bool positionStale;
  final HiddenPosition? hiddenPosition;
  final bool positionUnavailable;
  final bool alertPinned;

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    return switch (ride.stage) {
      TrackingStage.searching => _Searching(ride: ride, text: text),
      TrackingStage.operatorDispatch => _OperatorDispatch(ride: ride, text: text),
      TrackingStage.accepted ||
      TrackingStage.arrived ||
      TrackingStage.inProgress => _Following(
        ride: ride,
        text: text,
        position: position,
        positionLive: positionLive,
        positionStale: positionStale,
        hiddenPosition: hiddenPosition,
        positionUnavailable: positionUnavailable,
        alertPinned: alertPinned,
      ),
      TrackingStage.completed => _Completed(ride: ride, text: text, onBackHome: onBackHome),
      TrackingStage.paid => _Closed(
        key: const ValueKey<String>('tracking-paid'),
        icon: Icons.check_circle_outline,
        iconColor: FidjuColors.green,
        title: l10n.trackingPaidTitle,
        message: l10n.trackingPaidText,
        text: text,
        onBackHome: onBackHome,
      ),
      TrackingStage.cancelled => _Closed(
        key: const ValueKey<String>('tracking-cancelled'),
        icon: Icons.highlight_off,
        iconColor: FidjuColors.gray600,
        title: l10n.trackingCancelledTitle,
        message: l10n.trackingCancelledText,
        lead: switch (ride.cancelledBy) {
          CancellationAuthor.driver => l10n.trackingCancelledByDriver,
          CancellationAuthor.operator => l10n.trackingCancelledByOperator,
          null => null,
        },
        text: text,
        onBackHome: onBackHome,
      ),
      TrackingStage.unknown => Column(
        mainAxisSize: MainAxisSize.min,
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: <Widget>[
          StatusBanner(message: l10n.trackingUnknownStatus, variant: StatusBannerVariant.warning),
          const SizedBox(height: FidjuSpacing.lg),
          RideSummary(ride: ride, text: text),
        ],
      ),
    };
  }
}

class _NoRide extends StatelessWidget {
  const _NoRide({required this.text, this.showBackHome = true});

  final TextTheme text;

  /// Faux quand le bandeau de fin de session porte déjà « Se connecter » ou
  /// « Retour à l'accueil » : une seule action par écran.
  final bool showBackHome;

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    return Column(
      mainAxisSize: MainAxisSize.min,
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: <Widget>[
        StatusBanner(message: l10n.trackingNoRide, variant: StatusBannerVariant.warning),
        if (showBackHome) ...<Widget>[
          const SizedBox(height: FidjuSpacing.lg),
          FidjuButton(
            label: l10n.trackingBackHome,
            icon: Icons.home_outlined,
            onPressed: () => GoRouter.maybeOf(context)?.go('/'),
          ),
        ],
      ],
    );
  }
}

class _Searching extends StatelessWidget {
  const _Searching({required this.ride, required this.text});

  final TrackedRide ride;
  final TextTheme text;

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    return Column(
      mainAxisSize: MainAxisSize.min,
      crossAxisAlignment: CrossAxisAlignment.start,
      children: <Widget>[
        Semantics(
          liveRegion: true,
          child: Row(
            children: <Widget>[
              // Disque noir : garde l'anneau jaune identifiable (contraste > 3).
              ExcludeSemantics(
                child: Container(
                  padding: const EdgeInsets.all(FidjuSpacing.sm),
                  decoration: const BoxDecoration(
                    color: FidjuColors.black,
                    shape: BoxShape.circle,
                  ),
                  child: const SizedBox.square(
                    dimension: 64,
                    child: CircularProgressIndicator(
                      color: FidjuColors.yellow,
                      backgroundColor: FidjuColors.black,
                      strokeWidth: 4,
                    ),
                  ),
                ),
              ),
              const SizedBox(width: FidjuSpacing.lg),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: <Widget>[
                    Text(l10n.trackingSearchingTitle, style: text.titleLarge),
                    const SizedBox(height: FidjuSpacing.xs),
                    Text(l10n.trackingSearchingText, style: text.bodyLarge),
                  ],
                ),
              ),
            ],
          ),
        ),
        const SizedBox(height: FidjuSpacing.lg),
        RideSummary(ride: ride, text: text),
        // L1-RID-04 : l'annulation est offerte avant la prise en charge. Elle ouvre
        // l'écran de confirmation ; rien ne part avant « Confirmer l'annulation ».
        const SizedBox(height: FidjuSpacing.lg),
        _CancelRequestButton(rideId: ride.id),
      ],
    );
  }
}

/// « Annuler la demande » : bouton à contour noir, commun à la recherche et à l'attente de
/// l'opérateur (maquette, proposition 59).
class _CancelRequestButton extends StatelessWidget {
  const _CancelRequestButton({required this.rideId});

  final String rideId;

  @override
  Widget build(BuildContext context) => FidjuButton(
    key: const ValueKey<String>('tracking-cancel-request'),
    label: AppLocalizations.of(context).cancelRequestButton,
    variant: FidjuButtonVariant.secondary,
    onPressed: () => openCancellation(context, rideId),
  );
}

/// `DISPATCH_OPERATEUR` : icône d'attente sur disque jaune, titre, texte et rappel
/// de la course (maquette `p_aucun`).
class _OperatorDispatch extends StatelessWidget {
  const _OperatorDispatch({required this.ride, required this.text});

  final TrackedRide ride;
  final TextTheme text;

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    return Column(
      key: const ValueKey<String>('tracking-operator-dispatch'),
      mainAxisSize: MainAxisSize.min,
      crossAxisAlignment: CrossAxisAlignment.start,
      children: <Widget>[
        Semantics(
          liveRegion: true,
          container: true,
          child: Row(
            children: <Widget>[
              ExcludeSemantics(
                child: Container(
                  width: 80,
                  height: 80,
                  decoration: const BoxDecoration(
                    color: FidjuColors.yellow,
                    shape: BoxShape.circle,
                  ),
                  child: const Icon(
                    Icons.hourglass_empty,
                    color: FidjuColors.black,
                    size: 40,
                  ),
                ),
              ),
              const SizedBox(width: FidjuSpacing.lg),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: <Widget>[
                    Text(l10n.trackingOperatorDispatchTitle, style: text.titleLarge),
                    const SizedBox(height: FidjuSpacing.xs),
                    Text(l10n.trackingOperatorDispatchText, style: text.bodyLarge),
                  ],
                ),
              ),
            ],
          ),
        ),
        const SizedBox(height: FidjuSpacing.lg),
        RideSummary(ride: ride, text: text),
        const SizedBox(height: FidjuSpacing.lg),
        _CancelRequestButton(rideId: ride.id),
      ],
    );
  }
}

/// Au-delà de cette taille de texte, le lien « Annuler » passe sous le rappel de la course.
const double _linkBesideSummaryMaxScale = 1.3;

/// `ACCEPTEE`, `SUR_PLACE`, `EN_COURSE` : bandeau noir, trois étapes, carte du
/// chauffeur, rappel du montant et bouton Alerte (maquette `p_suivi`, sans carte ni boutons des
/// parties suivantes).
class _Following extends StatelessWidget {
  const _Following({
    required this.ride,
    required this.text,
    required this.position,
    required this.positionLive,
    required this.positionStale,
    required this.hiddenPosition,
    required this.positionUnavailable,
    required this.alertPinned,
  });

  final TrackedRide ride;
  final TextTheme text;
  final DriverPosition? position;
  final bool positionLive;

  /// Vrai quand la position est ancienne faute de nouvelle position (direct ouvert).
  final bool positionStale;

  /// Présent quand l'app a quitté le premier plan avec une position connue : ni carte, ni
  /// position, ni heure, ni durée ne sont dessinées, mais leur place est gardée (un cadre
  /// vide), pour que « Alerte » et les autres boutons ne bougent pas. [position] est alors
  /// `null`.
  final HiddenPosition? hiddenPosition;

  /// Vrai quand la position n'est plus demandée (refus consécutifs du direct).
  final bool positionUnavailable;

  /// Vrai quand le bouton « Alerte » est épinglé par l'écran, hors de cette colonne.
  final bool alertPinned;

  /// Bandeau de `ACCEPTEE` : le temps d'arrivée en minutes seulement quand le cœur l'a servi
  /// avec la position reçue en direct (jamais une durée inventée, jamais « 0 min », jamais un
  /// temps resté d'avant une coupure du direct ou d'une position périmée) ; sinon
  /// « Votre chauffeur arrive ».
  String _acceptedTitle(AppLocalizations l10n) {
    final int? minutes = positionLive ? etaMinutes(position?.pickupEtaSeconds) : null;
    return minutes == null ? l10n.trackingAcceptedTitle : l10n.trackingAcceptedEtaTitle(minutes);
  }

  /// Hauteur de [value] écrit avec [style] sur [width] dp, à la taille de texte du téléphone.
  double _textHeight(BuildContext context, String value, TextStyle style, double width) {
    final TextPainter painter = TextPainter(
      // Comme `Text` : le style du texte se pose sur celui dont il hérite.
      text: TextSpan(text: value, style: DefaultTextStyle.of(context).style.merge(style)),
      textDirection: Directionality.of(context),
      textScaler: MediaQuery.textScalerOf(context),
    )..layout(maxWidth: width);
    final double height = painter.height;
    painter.dispose();
    return height;
  }

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final (String title, IconData icon, int current) = switch (ride.stage) {
      TrackingStage.arrived => (l10n.trackingArrivedTitle, Icons.schedule_outlined, 1),
      TrackingStage.inProgress => (
        ride.destinationName != null
            ? l10n.trackingInProgressToTitle(ride.destinationName!)
            : l10n.trackingInProgressTitle,
        Icons.navigation_outlined,
        2,
      ),
      _ => (_acceptedTitle(l10n), Icons.schedule_outlined, 0),
    };
    // Titre qu'aurait le bandeau avec la durée : sa hauteur seulement est gardée, jamais son texte.
    final int? hiddenMinutes = ride.stage == TrackingStage.accepted
        ? hiddenPosition?.minutes
        : null;
    final String? reservedTitle = hiddenMinutes == null
        ? null
        : l10n.trackingAcceptedEtaTitle(hiddenMinutes);
    return Column(
      mainAxisSize: MainAxisSize.min,
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: <Widget>[
        Semantics(
          liveRegion: true,
          container: true,
          child: DecoratedBox(
            key: const ValueKey<String>('tracking-status'),
            decoration: BoxDecoration(
              color: FidjuColors.black,
              borderRadius: BorderRadius.circular(FidjuRadii.card),
            ),
            child: Padding(
              padding: const EdgeInsets.all(FidjuSpacing.lg),
              child: Row(
                children: <Widget>[
                  ExcludeSemantics(child: Icon(icon, color: FidjuColors.yellow, size: 28)),
                  const SizedBox(width: FidjuSpacing.md),
                  Expanded(
                    child: LayoutBuilder(
                      builder: (BuildContext context, BoxConstraints constraints) {
                        final TextStyle style = text.titleLarge!.copyWith(color: FidjuColors.white);
                        return ConstrainedBox(
                          // Position masquée : le bandeau garde la hauteur qu'avait le titre
                          // avec la durée, qui n'est pas écrite.
                          constraints: BoxConstraints(
                            minHeight: reservedTitle == null
                                ? 0
                                : _textHeight(context, reservedTitle, style, constraints.maxWidth),
                          ),
                          child: Align(
                            alignment: AlignmentDirectional.centerStart,
                            child: Text(title, style: style),
                          ),
                        );
                      },
                    ),
                  ),
                ],
              ),
            ),
          ),
        ),
        const SizedBox(height: FidjuSpacing.lg),
        if (hiddenPosition != null) ...<Widget>[
          TrackingMapPlaceholder(freshness: hiddenPosition!.freshness),
          const SizedBox(height: FidjuSpacing.lg),
        ] else if (position != null) ...<Widget>[
          TrackingMapCard(
            ride: ride,
            position: position!,
            live: positionLive,
            stale: positionStale,
          ),
          const SizedBox(height: FidjuSpacing.lg),
        ] else ...<Widget>[
          _PositionWaiting(text: text, unavailable: positionUnavailable),
          const SizedBox(height: FidjuSpacing.lg),
        ],
        _Steps(current: current, text: text),
        const SizedBox(height: FidjuSpacing.lg),
        if (ride.driver != null || ride.vehicle != null) ...<Widget>[
          _DriverCard(driver: ride.driver, vehicle: ride.vehicle, text: text),
          const SizedBox(height: FidjuSpacing.lg),
        ],
        // L1-RID-04 : le lien « Annuler » est offert en `ACCEPTEE` et `SUR_PLACE`, jamais en
        // `EN_COURSE` (le cœur refuse `409` après la prise en charge). Il ouvre l'écran de
        // confirmation ; rien ne part avant « Confirmer l'annulation ».
        if (ride.stage == TrackingStage.inProgress)
          RideSummary(ride: ride, text: text)
        else if (MediaQuery.textScalerOf(context).scale(10) / 10 > _linkBesideSummaryMaxScale)
          // Texte très agrandi : le lien passe sous le rappel, à droite, au lieu de le
          // comprimer.
          Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: <Widget>[
              RideSummary(ride: ride, text: text),
              Align(alignment: Alignment.centerRight, child: _CancelRideLink(rideId: ride.id)),
            ],
          )
        else
          Row(
            crossAxisAlignment: CrossAxisAlignment.center,
            children: <Widget>[
              Expanded(child: RideSummary(ride: ride, text: text)),
              const SizedBox(width: FidjuSpacing.sm),
              _CancelRideLink(rideId: ride.id),
            ],
          ),
        if (!alertPinned) ...<Widget>[
          const SizedBox(height: FidjuSpacing.lg),
          _RideActions(rideId: ride.id),
        ] else if (_stacksActions(context)) ...<Widget>[
          const SizedBox(height: FidjuSpacing.lg),
          _ShareButton(rideId: ride.id),
        ],
      ],
    );
  }
}

/// Texte très agrandi : les actions du suivi s'empilent (charte, « Partage du trajet »).
bool _stacksActions(BuildContext context) =>
    MediaQuery.textScalerOf(context).scale(10) / 10 > _linkBesideSummaryMaxScale;

/// « Partager mon trajet » puis « Alerte », dernier geste de l'écran (maquette `p_suivi`).
class _RideActions extends StatelessWidget {
  const _RideActions({required this.rideId});

  final String rideId;

  @override
  Widget build(BuildContext context) {
    final Widget share = _ShareButton(rideId: rideId);
    final Widget alert = _AlertButton(rideId: rideId);
    if (_stacksActions(context)) {
      return Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: <Widget>[share, const SizedBox(height: FidjuSpacing.sm), alert],
      );
    }
    return IntrinsicHeight(
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: <Widget>[
          Expanded(child: share),
          const SizedBox(width: FidjuSpacing.sm),
          Expanded(child: alert),
        ],
      ),
    );
  }
}

/// « Partager mon trajet » (L1-RID-04), de `ACCEPTEE` à `EN_COURSE`.
class _ShareButton extends StatelessWidget {
  const _ShareButton({required this.rideId});

  final String rideId;

  @override
  Widget build(BuildContext context) => _ActionTile(
    key: const ValueKey<String>('tracking-share'),
    label: AppLocalizations.of(context).shareTitle,
    icon: Icons.share_outlined,
    background: FidjuColors.white,
    foreground: FidjuColors.black,
    border: const BorderSide(color: FidjuColors.gray200, width: 1.5),
    onPressed: () => openShare(context, rideId),
  );
}

/// Bouton « Alerte ». ADR 0024 : l'alerte est offerte dès `ACCEPTEE`, jusqu'à `EN_COURSE`
/// seulement. Rouge de la charte.
class _AlertButton extends StatelessWidget {
  const _AlertButton({required this.rideId});

  final String rideId;

  @override
  Widget build(BuildContext context) => _ActionTile(
    key: const ValueKey<String>('tracking-alert'),
    label: AppLocalizations.of(context).alertButton,
    icon: Icons.warning_amber_rounded,
    background: FidjuColors.red,
    foreground: FidjuColors.white,
    border: BorderSide.none,
    onPressed: () => unawaited(openPassengerAlert(context, rideId)),
  );
}

/// Action du suivi : icône au-dessus du libellé, 72 dp au moins.
class _ActionTile extends StatelessWidget {
  const _ActionTile({
    super.key,
    required this.label,
    required this.icon,
    required this.background,
    required this.foreground,
    required this.border,
    required this.onPressed,
  });

  final String label;
  final IconData icon;
  final Color background;
  final Color foreground;
  final BorderSide border;
  final VoidCallback onPressed;

  @override
  Widget build(BuildContext context) {
    final TextStyle style = FidjuTypography.of(
      context,
    ).labelMedium!.copyWith(color: foreground, fontWeight: FontWeight.w700);
    return TextButton(
      onPressed: onPressed,
      style: ButtonStyle(
        minimumSize: const WidgetStatePropertyAll<Size>(Size(48, 72)),
        padding: const WidgetStatePropertyAll<EdgeInsets>(
          EdgeInsets.symmetric(horizontal: FidjuSpacing.sm, vertical: FidjuSpacing.xs),
        ),
        backgroundColor: WidgetStatePropertyAll<Color>(background),
        foregroundColor: WidgetStatePropertyAll<Color>(foreground),
        side: WidgetStatePropertyAll<BorderSide>(border),
        shape: WidgetStatePropertyAll<OutlinedBorder>(
          RoundedRectangleBorder(borderRadius: BorderRadius.circular(FidjuRadii.button)),
        ),
      ),
      child: Column(
        mainAxisSize: MainAxisSize.min,
        mainAxisAlignment: MainAxisAlignment.center,
        children: <Widget>[
          ExcludeSemantics(child: Icon(icon, size: 24)),
          const SizedBox(height: 2),
          Text(label, textAlign: TextAlign.center, style: style),
        ],
      ),
    );
  }
}

/// Ligne qui dit que la position du tricycle n'est pas encore arrivée, ou, quand elle n'est
/// plus demandée, qu'elle n'est pas disponible : la carte n'apparaît qu'avec la première
/// position, et l'écran reste complet sans elle.
class _PositionWaiting extends StatelessWidget {
  const _PositionWaiting({required this.text, required this.unavailable});

  final TextTheme text;
  final bool unavailable;

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    return Row(
      key: const ValueKey<String>('tracking-position-waiting'),
      crossAxisAlignment: CrossAxisAlignment.start,
      children: <Widget>[
        const ExcludeSemantics(
          child: Icon(Icons.location_searching, size: 20, color: FidjuColors.gray600),
        ),
        const SizedBox(width: FidjuSpacing.sm),
        Expanded(
          child: Text(
            unavailable ? l10n.trackingPositionUnavailable : l10n.trackingPositionWaiting,
            style: text.bodyMedium!.copyWith(color: FidjuColors.gray600),
          ),
        ),
      ],
    );
  }
}

/// Lien « Annuler » du suivi (maquette `p_suivi`) : texte souligné, zone tactile de 48 dp au
/// moins. Un lecteur d'écran lit « Annuler la course ».
class _CancelRideLink extends StatelessWidget {
  const _CancelRideLink({required this.rideId});

  final String rideId;

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final TextStyle style = FidjuTypography.of(context).labelLarge!.copyWith(
      fontWeight: FontWeight.w600,
      decoration: TextDecoration.underline,
      color: FidjuColors.black,
    );
    return Semantics(
      button: true,
      label: l10n.cancelRideLinkSemantics,
      excludeSemantics: true,
      onTap: () => openCancellation(context, rideId),
      child: TextButton(
        key: const ValueKey<String>('tracking-cancel-ride'),
        onPressed: () => openCancellation(context, rideId),
        style: ButtonStyle(
          minimumSize: WidgetStatePropertyAll<Size>(
            Size(FidjuMetrics.touchTarget(context), FidjuMetrics.touchTarget(context)),
          ),
          padding: const WidgetStatePropertyAll<EdgeInsets>(
            EdgeInsets.symmetric(horizontal: FidjuSpacing.md, vertical: FidjuSpacing.sm),
          ),
          foregroundColor: const WidgetStatePropertyAll<Color>(FidjuColors.black),
          textStyle: WidgetStatePropertyAll<TextStyle>(style),
          shape: WidgetStatePropertyAll<OutlinedBorder>(
            RoundedRectangleBorder(borderRadius: BorderRadius.circular(FidjuRadii.small)),
          ),
        ),
        child: Text(l10n.cancelRideLink, style: style),
      ),
    );
  }
}

class _Steps extends StatelessWidget {
  const _Steps({required this.current, required this.text});

  /// Rang (de 0 à 2) de l'étape en cours.
  final int current;
  final TextTheme text;

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final List<String> names = <String>[
      l10n.trackingStepAccepted,
      l10n.trackingStepArrived,
      l10n.trackingStepInProgress,
    ];
    return Column(
      key: const ValueKey<String>('tracking-steps'),
      crossAxisAlignment: CrossAxisAlignment.start,
      children: <Widget>[
        for (int i = 0; i < names.length; i++)
          _Step(
            number: i + 1,
            name: names[i],
            state: i < current
                ? _StepState.done
                : (i == current ? _StepState.current : _StepState.upcoming),
            text: text,
          ),
      ],
    );
  }
}

enum _StepState { done, current, upcoming }

class _Step extends StatelessWidget {
  const _Step({
    required this.number,
    required this.name,
    required this.state,
    required this.text,
  });

  final int number;
  final String name;
  final _StepState state;
  final TextTheme text;

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final String stateLabel = switch (state) {
      _StepState.done => l10n.trackingStepDone,
      _StepState.current => l10n.trackingStepCurrent,
      _StepState.upcoming => l10n.trackingStepUpcoming,
    };
    final (Color background, Color foreground) = switch (state) {
      _StepState.done => (FidjuColors.green, FidjuColors.white),
      _StepState.current => (FidjuColors.yellow, FidjuColors.black),
      _StepState.upcoming => (FidjuColors.gray200, FidjuColors.gray600),
    };
    return Semantics(
      container: true,
      excludeSemantics: true,
      label: l10n.trackingStepSemantics('$number', name, stateLabel),
      child: Padding(
        padding: const EdgeInsets.symmetric(vertical: FidjuSpacing.xs),
        child: Row(
          children: <Widget>[
            Container(
              width: 32,
              height: 32,
              alignment: Alignment.center,
              decoration: BoxDecoration(color: background, shape: BoxShape.circle),
              child: state == _StepState.done
                  ? Icon(Icons.check, size: 20, color: foreground)
                  : Text('$number', style: text.labelMedium!.copyWith(color: foreground)),
            ),
            const SizedBox(width: FidjuSpacing.md),
            Expanded(
              child: Text(
                name,
                style: state == _StepState.current
                    ? text.labelLarge
                    : text.bodyLarge!.copyWith(
                        color: state == _StepState.upcoming ? FidjuColors.gray600 : null,
                      ),
              ),
            ),
          ],
        ),
      ),
    );
  }
}

/// Carte du chauffeur : initiale du prénom (ADR 0018), prénom, note ou « Nouveau
/// chauffeur » (ADR 0033), tricycle et plaque. Seul ce que le contrat sert au
/// passager y figure.
class _DriverCard extends StatelessWidget {
  const _DriverCard({required this.driver, required this.vehicle, required this.text});

  final TrackedDriver? driver;
  final TrackedVehicle? vehicle;
  final TextTheme text;

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final TrackedDriver? driver = this.driver;
    final TrackedVehicle? vehicle = this.vehicle;
    final String name = driver?.firstName ?? l10n.trackingDriverFallback;
    final double? rating = driver?.averageRating;
    final String? vehicleLine = vehicle == null
        ? null
        : (vehicle.fleetNumber != null
              ? l10n.trackingVehicle(vehicle.fleetNumber!, vehicle.plateNumber)
              : l10n.trackingVehiclePlate(vehicle.plateNumber));
    return Semantics(
      container: true,
      label: l10n.trackingDriverCardLabel,
      child: DecoratedBox(
        key: const ValueKey<String>('tracking-driver'),
        decoration: BoxDecoration(
          color: FidjuColors.gray50,
          borderRadius: BorderRadius.circular(FidjuRadii.card),
        ),
        child: Padding(
          padding: const EdgeInsets.all(FidjuSpacing.md),
          child: Row(
            children: <Widget>[
              ExcludeSemantics(
                child: CircleAvatar(
                  radius: 24,
                  backgroundColor: FidjuColors.yellow,
                  foregroundColor: FidjuColors.black,
                  child: driver == null
                      ? const Icon(Icons.person_outline)
                      : Text(
                          String.fromCharCode(name.runes.first).toUpperCase(),
                          style: text.titleLarge,
                        ),
                ),
              ),
              const SizedBox(width: FidjuSpacing.md),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: <Widget>[
                    Wrap(
                      spacing: FidjuSpacing.sm,
                      runSpacing: FidjuSpacing.xs,
                      crossAxisAlignment: WrapCrossAlignment.center,
                      children: <Widget>[
                        Text(name, style: text.labelLarge),
                        if (driver != null && rating != null)
                          _RatingPill(rating: rating, text: text)
                        else if (driver != null)
                          _NewDriverBadge(text: text),
                      ],
                    ),
                    if (vehicleLine != null)
                      // Une seule ligne, réduite si besoin : la plaque ne se coupe jamais au tiret.
                      FittedBox(
                        fit: BoxFit.scaleDown,
                        alignment: AlignmentDirectional.centerStart,
                        child: Text(
                          vehicleLine,
                          style: text.bodyMedium,
                          maxLines: 1,
                          softWrap: false,
                        ),
                      ),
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

/// Note moyenne « 4,8 ★ » : la valeur du serveur, sans calcul ni arrondi. Le
/// lecteur d'écran annonce « Note moyenne 4,8 sur 5 » (l'étoile n'est pas lue).
class _RatingPill extends StatelessWidget {
  const _RatingPill({required this.rating, required this.text});

  final double rating;
  final TextTheme text;

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final String value = formatRating(rating);
    return Semantics(
      container: true,
      label: l10n.trackingDriverRatingSemantics(value),
      excludeSemantics: true,
      child: DecoratedBox(
        key: const ValueKey<String>('tracking-rating'),
        decoration: BoxDecoration(
          color: FidjuColors.black,
          borderRadius: BorderRadius.circular(FidjuRadii.button),
        ),
        child: Padding(
          padding: const EdgeInsets.symmetric(
            horizontal: FidjuSpacing.smPlus,
            vertical: FidjuSpacing.xs,
          ),
          child: Row(
            mainAxisSize: MainAxisSize.min,
            children: <Widget>[
              Text(value, style: text.labelMedium!.copyWith(color: FidjuColors.white)),
              const SizedBox(width: FidjuSpacing.xs),
              const Icon(Icons.star_rounded, size: 16, color: FidjuColors.yellow),
            ],
          ),
        ),
      ),
    );
  }
}

class _NewDriverBadge extends StatelessWidget {
  const _NewDriverBadge({required this.text});

  final TextTheme text;

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    return DecoratedBox(
      key: const ValueKey<String>('tracking-new-driver'),
      decoration: BoxDecoration(
        color: FidjuColors.yellow,
        borderRadius: BorderRadius.circular(FidjuRadii.button),
      ),
      child: Padding(
        padding: const EdgeInsets.symmetric(
          horizontal: FidjuSpacing.smPlus,
          vertical: FidjuSpacing.xs,
        ),
        child: Text(l10n.trackingDriverNew, style: text.labelMedium),
      ),
    );
  }
}

/// `TERMINEE` : arrivée et montant dû (maquette `p_arrivee`). Le paiement Wave
/// depuis l'app est une autre partie : seule la consigne en espèces est donnée.
class _Completed extends StatelessWidget {
  const _Completed({required this.ride, required this.text, required this.onBackHome});

  final TrackedRide ride;
  final TextTheme text;
  final VoidCallback onBackHome;

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final String amount = l10n.priceAmount(formatXofNumber(ride.amountDueXof));
    return Column(
      mainAxisSize: MainAxisSize.min,
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: <Widget>[
        Semantics(
          liveRegion: true,
          container: true,
          child: Row(
            children: <Widget>[
              const ExcludeSemantics(
                child: Icon(Icons.flag_outlined, color: FidjuColors.green, size: 32),
              ),
              const SizedBox(width: FidjuSpacing.md),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: <Widget>[
                    Text(l10n.trackingCompletedTitle, style: text.titleLarge),
                    if (ride.destinationName != null)
                      Text(ride.destinationName!, style: text.bodyLarge),
                  ],
                ),
              ),
            ],
          ),
        ),
        const SizedBox(height: FidjuSpacing.lg),
        Semantics(
          container: true,
          child: DecoratedBox(
            key: const ValueKey<String>('tracking-amount-due'),
            decoration: BoxDecoration(
              color: FidjuColors.gray50,
              borderRadius: BorderRadius.circular(FidjuRadii.card),
            ),
            child: Padding(
              padding: const EdgeInsets.all(FidjuSpacing.lg),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: <Widget>[
                  Text(l10n.trackingAmountDueLabel, style: text.bodyMedium),
                  // Réduit au lieu de se couper (« FCF / A ») quand le texte est agrandi.
                  FittedBox(
                    fit: BoxFit.scaleDown,
                    alignment: AlignmentDirectional.centerStart,
                    child: Text(amount, style: text.displayLarge, maxLines: 1, softWrap: false),
                  ),
                  Text(l10n.priceOfferFixed, style: text.bodyMedium),
                ],
              ),
            ),
          ),
        ),
        const SizedBox(height: FidjuSpacing.lg),
        _PaymentNote(
          message: ride.paymentMethod == PassengerPaymentMethod.cash
              ? l10n.trackingCashInstruction(amount)
              : l10n.trackingWavePending(amount),
          text: text,
        ),
        const SizedBox(height: FidjuSpacing.xxl),
        FidjuButton(
          label: l10n.trackingBackHome,
          icon: Icons.home_outlined,
          variant: FidjuButtonVariant.secondary,
          onPressed: onBackHome,
        ),
      ],
    );
  }
}

/// Consigne de paiement à la fin de la course : encart neutre, comme le rappel
/// de la course (ni alerte ni avertissement).
class _PaymentNote extends StatelessWidget {
  const _PaymentNote({required this.message, required this.text});

  final String message;
  final TextTheme text;

  @override
  Widget build(BuildContext context) => Semantics(
    container: true,
    liveRegion: true,
    child: DecoratedBox(
      key: const ValueKey<String>('tracking-payment-note'),
      decoration: BoxDecoration(
        color: FidjuColors.gray50,
        borderRadius: BorderRadius.circular(FidjuRadii.card),
      ),
      child: Padding(
        padding: const EdgeInsets.all(FidjuSpacing.md),
        child: Row(
          children: <Widget>[
            const ExcludeSemantics(child: Icon(Icons.payments_outlined)),
            const SizedBox(width: FidjuSpacing.md),
            Expanded(child: Text(message, style: text.labelLarge)),
          ],
        ),
      ),
    ),
  );
}

/// `PAYEE` et `ANNULEE` : message de fin et retour à l'accueil.
class _Closed extends StatelessWidget {
  const _Closed({
    super.key,
    required this.icon,
    required this.iconColor,
    required this.title,
    required this.message,
    this.lead,
    required this.text,
    required this.onBackHome,
  });

  final IconData icon;
  final Color iconColor;
  final String title;
  final String message;

  /// Ligne sous le titre, avant [message] (qui a annulé la course) ; `null` sans elle.
  final String? lead;
  final TextTheme text;
  final VoidCallback onBackHome;

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    return Column(
      mainAxisSize: MainAxisSize.min,
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: <Widget>[
        ExcludeSemantics(child: Icon(icon, color: iconColor, size: 64)),
        const SizedBox(height: FidjuSpacing.lg),
        Semantics(
          liveRegion: true,
          container: true,
          child: Column(
            children: <Widget>[
              Text(title, style: text.headlineLarge, textAlign: TextAlign.center),
              if (lead != null) ...<Widget>[
                const SizedBox(height: FidjuSpacing.lg),
                Text(lead!, style: text.bodyLarge, textAlign: TextAlign.center),
              ],
              SizedBox(height: lead == null ? FidjuSpacing.sm : FidjuSpacing.lg),
              Text(message, style: text.bodyLarge, textAlign: TextAlign.center),
            ],
          ),
        ),
        const SizedBox(height: FidjuSpacing.xxl),
        FidjuButton(
          label: l10n.trackingBackHome,
          icon: Icons.home_outlined,
          onPressed: onBackHome,
        ),
      ],
    );
  }
}
