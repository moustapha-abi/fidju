import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../l10n/generated/app_localizations.dart';
import 'ride_controller.dart';
import 'ride_format.dart';
import 'ride_models.dart';
import 'ride_state.dart';
import 'widgets/offline_strip.dart';
import 'widgets/ride_button.dart';
import 'widgets/ride_scaffold.dart';

/// Écrans « Vers le passager » (course `ACCEPTEE`) et « Sur place » (course
/// `SUR_PLACE`) de l'app chauffeur (L1-RID-04, première partie chauffeur).
///
/// Prend l'identifiant de la course en paramètre : la réception de `RIDE_ASSIGNED`
/// par le WebSocket, qui le donnera à l'app, vient dans une partie suivante. Ne
/// fait aucun appel réseau : tout passe par [RideController].
class RideScreen extends ConsumerStatefulWidget {
  const RideScreen({super.key, required this.rideId});

  final String rideId;

  @override
  ConsumerState<RideScreen> createState() => _RideScreenState();
}

class _RideScreenState extends ConsumerState<RideScreen> {
  @override
  void initState() {
    super.initState();
    _open();
  }

  @override
  void didUpdateWidget(RideScreen oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.rideId != widget.rideId) _open();
  }

  /// Hors de la construction : un provider ne se modifie pas pendant `build`.
  void _open() {
    scheduleMicrotask(() {
      if (mounted) unawaited(ref.read(rideControllerProvider.notifier).open(widget.rideId));
    });
  }

  @override
  Widget build(BuildContext context) {
    final RideState state = ref.watch(rideControllerProvider);
    final RideController controller = ref.read(rideControllerProvider.notifier);
    final AppLocalizations l10n = AppLocalizations.of(context);

    Widget scaffold({required Widget body, List<Widget> actions = const <Widget>[]}) => RideScaffold(
      banner: state.offline ? RideOfflineStrip(message: l10n.rideOfflineBanner) : null,
      body: body,
      actions: actions,
    );

    final RideAction? action = state.action;
    final DriverRide? ride = state.ride;
    final Widget refresh = RideButton(label: l10n.rideRefresh, onPressed: controller.reload);

    switch (state.phase) {
      case RidePhase.loading:
        return scaffold(
          body: Padding(
            padding: const EdgeInsets.symmetric(vertical: FidjuSpacing.xxxl),
            child: Center(child: _Busy(message: l10n.rideLoading)),
          ),
        );
      case RidePhase.loadFailed:
        return scaffold(
          body: _Notice(
            icon: Icons.error_outline,
            title: l10n.rideLoadFailedTitle,
            text: failureText(l10n, state.failure),
            traceId: state.traceId,
          ),
          // Relecture seulement : jamais une action.
          actions: <Widget>[refresh],
        );
      case RidePhase.ready:
      case RidePhase.sending:
        if (ride == null) return scaffold(body: const SizedBox.shrink());
        final bool sending = state.phase == RidePhase.sending;
        final bool onSite = ride.status == RideStatus.onSite;
        return scaffold(
          body: _RideBlock(ride: ride, showEta: !state.offline),
          actions: <Widget>[
            if (onSite)
              RideButton(
                label: sending ? l10n.rideStartSending : l10n.rideStart,
                icon: Icons.navigation_outlined,
                busy: sending,
                onPressed: sending ? null : controller.start,
              )
            else
              RideButton(
                label: sending ? l10n.rideArriveSending : l10n.rideArrive,
                busy: sending,
                onPressed: sending ? null : controller.arrive,
              ),
          ],
        );
      case RidePhase.queued:
        if (ride == null) return scaffold(body: const SizedBox.shrink());
        final String? readFailure = queuedReadFailureText(l10n, state.failure);
        // Rien n'a été accepté : le statut reste celui du cœur, le texte dit la suite.
        return scaffold(
          body: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: <Widget>[
              // Le statut reste celui du cœur ; la carte du lieu cède la place au message.
              _RideBlock(ride: ride, showEta: false, showCard: false),
              const SizedBox(height: FidjuSpacing.xl),
              _Notice(
                icon: Icons.schedule,
                title: action == RideAction.start ? l10n.rideQueuedStartTitle : l10n.rideQueuedArriveTitle,
                text: action == RideAction.start ? l10n.rideQueuedStartText : l10n.rideQueuedArriveText,
                // Une lecture qui a échoué pendant l'attente n'est qu'une indication :
                // l'attente, elle, reste affichée. Sa référence de support n'est
                // montrée qu'avec son libellé.
                failure: readFailure,
                traceId: readFailure == null ? null : state.traceId,
                extra: l10n.rideQueuedKeepOn,
              ),
            ],
          ),
          actions: <Widget>[refresh],
        );
      case RidePhase.uncertain:
        return scaffold(
          body: _Notice(
            icon: Icons.help_outline,
            title: l10n.rideUncertainTitle,
            text: action == RideAction.start ? l10n.rideUncertainStartText : l10n.rideUncertainArriveText,
          ),
          // « Actualiser » relit la course ; pas de nouvel envoi, qui aurait une autre clé.
          actions: <Widget>[refresh],
        );
      case RidePhase.expired:
        if (ride == null) return scaffold(body: const SizedBox.shrink());
        final bool expiredStart = action == RideAction.start;
        return scaffold(
          body: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: <Widget>[
              _RideBlock(ride: ride, showEta: !state.offline, showCard: false),
              const SizedBox(height: FidjuSpacing.xl),
              _Notice(
                icon: Icons.error_outline,
                title: l10n.rideExpiredTitle,
                text: expiredStart ? l10n.rideExpiredStartText : l10n.rideExpiredArriveText,
              ),
            ],
          ),
          // Le geste est de nouveau possible : une nouvelle action, une nouvelle clé.
          actions: <Widget>[
            if (ride.status == RideStatus.onSite)
              RideButton(
                label: l10n.rideStart,
                icon: Icons.navigation_outlined,
                onPressed: controller.start,
              )
            else
              RideButton(label: l10n.rideArrive, onPressed: controller.arrive),
          ],
        );
      case RidePhase.refused:
        return scaffold(
          body: _Notice(
            icon: Icons.error_outline,
            title: l10n.rideRefusedTitle,
            text: failureText(l10n, state.failure),
            traceId: state.traceId,
          ),
          actions: <Widget>[refresh],
        );
      case RidePhase.closed:
        final bool cancelled = ride?.status == RideStatus.cancelled;
        return scaffold(
          body: _Notice(
            icon: cancelled ? Icons.cancel_outlined : Icons.info_outline,
            title: cancelled ? l10n.rideClosedCancelledTitle : l10n.rideClosedOtherTitle,
            text: cancelled ? l10n.rideClosedCancelledText : l10n.rideClosedOtherText,
          ),
        );
    }
  }
}

/// Texte du dernier refus ou échec, d'après le fichier de traduction.
String failureText(AppLocalizations l10n, RideFailure? failure) => switch (failure) {
  RideFailure.network => l10n.rideFailureNetwork,
  RideFailure.notFound => l10n.rideFailureNotFound,
  RideFailure.forbidden => l10n.rideFailureForbidden,
  RideFailure.sessionRequired => l10n.rideFailureSessionRequired,
  RideFailure.invalidTransition => l10n.rideFailureInvalidTransition,
  RideFailure.notActive => l10n.rideFailureNotActive,
  RideFailure.refused => l10n.rideFailureRefused,
  // Hors d'un refus du cœur, l'état est incertain : on n'affirme pas « refusé ».
  RideFailure.unexpected || null => l10n.rideFailureUnexpected,
};

/// Libellé d'un échec de lecture survenu pendant qu'une action attend son envoi,
/// ou `null` quand il ne doit pas s'afficher.
///
/// Seuls `network` et `unexpected` disent la vérité sous « sera envoyée au retour
/// du réseau » : la course n'a pas pu être relue, rien de plus. Tout autre échec
/// (transition invalide, introuvable, accès refusé, session…) contredirait ce texte
/// ou affirmerait un état que l'attente n'a pas tranché ; le choix prudent est de
/// ne rien afficher de lui : l'attente reste, la clé reste suivie, et « Actualiser »
/// ou le résultat tardif de l'action tranchera.
String? queuedReadFailureText(AppLocalizations l10n, RideFailure? failure) => switch (failure) {
  RideFailure.network => l10n.rideFailureNetworkQueued,
  RideFailure.unexpected => l10n.rideFailureUnexpected,
  _ => null,
};

/// Pastille de statut, puis carte du lieu ou de la consigne.
class _RideBlock extends StatelessWidget {
  const _RideBlock({required this.ride, required this.showEta, this.showCard = true});

  final DriverRide ride;

  /// Carte du lieu ou de la consigne sous la pastille.
  final bool showCard;

  /// Temps d'arrivée estimé : retiré quand le cœur ne répond plus, il n'est plus à jour.
  final bool showEta;

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final TextTheme theme = FidjuTypography.of(context);
    final bool onSite = ride.status == RideStatus.onSite;
    final int? eta = ride.pickupEtaSeconds;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: <Widget>[
        Align(
          alignment: AlignmentDirectional.centerStart,
          child: _StatusPill(label: onSite ? l10n.rideStatusOnSite : l10n.rideStatusToPassenger),
        ),
        if (showCard) const SizedBox(height: FidjuSpacing.lg),
        if (showCard)
          _DarkCard(
            children: onSite
                ? <Widget>[
                    Text(
                      l10n.rideOnSiteTitle,
                      style: theme.headlineLarge!.copyWith(color: FidjuColors.white),
                    ),
                    const SizedBox(height: FidjuSpacing.xs),
                    Text(
                      l10n.rideOnSiteHint,
                      style: theme.bodyLarge!.copyWith(color: FidjuColors.gray200),
                    ),
                  ]
                : <Widget>[
                    Text(
                      l10n.ridePickupTitle,
                      style: theme.bodySmall!.copyWith(color: FidjuColors.gray200),
                    ),
                    const SizedBox(height: FidjuSpacing.xs),
                    Text(
                      ride.pickupLabel ?? l10n.ridePickupUnknown,
                      style: theme.headlineLarge!.copyWith(color: FidjuColors.white),
                    ),
                    if (ride.passengerName != null) ...<Widget>[
                      const SizedBox(height: FidjuSpacing.xs),
                      Text(
                        l10n.ridePassenger(ride.passengerName!),
                        style: theme.bodyLarge!.copyWith(color: FidjuColors.gray200),
                      ),
                    ],
                    if (showEta && eta != null) ...<Widget>[
                      const SizedBox(height: FidjuSpacing.md),
                      Row(
                        children: <Widget>[
                          const ExcludeSemantics(
                            child: Icon(Icons.near_me_outlined, color: FidjuColors.yellow, size: 22),
                          ),
                          const SizedBox(width: FidjuSpacing.sm),
                          Expanded(
                            child: Text(
                              l10n.rideEta(etaMinutes(eta)),
                              style: theme.bodyLarge!.copyWith(
                                color: FidjuColors.white,
                                fontWeight: FontWeight.w700,
                              ),
                            ),
                          ),
                        ],
                      ),
                    ],
                  ],
          ),
      ],
    );
  }
}

/// Pastille jaune du statut, avec son point noir (maquette).
class _StatusPill extends StatelessWidget {
  const _StatusPill({required this.label});

  final String label;

  @override
  Widget build(BuildContext context) => Semantics(
    liveRegion: true,
    container: true,
    child: DecoratedBox(
      decoration: BoxDecoration(
        color: FidjuColors.yellow,
        borderRadius: BorderRadius.circular(FidjuRadii.dialog * 2),
      ),
      child: Padding(
        padding: const EdgeInsets.symmetric(horizontal: FidjuSpacing.lg, vertical: FidjuSpacing.sm),
        child: Row(
          mainAxisSize: MainAxisSize.min,
          children: <Widget>[
            const ExcludeSemantics(
              child: SizedBox.square(
                dimension: 12,
                child: DecoratedBox(
                  decoration: BoxDecoration(color: FidjuColors.black, shape: BoxShape.circle),
                ),
              ),
            ),
            const SizedBox(width: FidjuSpacing.sm),
            Flexible(
              child: Text(
                label,
                style: FidjuTypography.of(context).labelLarge!.copyWith(color: FidjuColors.black),
              ),
            ),
          ],
        ),
      ),
    ),
  );
}

/// Carte sombre du panneau (`#262626`, comme le bandeau hors réseau).
class _DarkCard extends StatelessWidget {
  const _DarkCard({required this.children});

  final List<Widget> children;

  @override
  Widget build(BuildContext context) => DecoratedBox(
    decoration: BoxDecoration(
      color: RideOfflineStrip.background,
      borderRadius: BorderRadius.circular(FidjuRadii.card),
    ),
    child: Padding(
      padding: const EdgeInsets.all(FidjuSpacing.lg),
      child: Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: children),
    ),
  );
}

/// Message d'état sur le panneau noir : pictogramme, titre, texte, libellé d'échec
/// de lecture, référence du support, puis consigne en dernier. Texte blanc et
/// pictogramme jaune (contrastes AA sur noir).
class _Notice extends StatelessWidget {
  const _Notice({
    required this.icon,
    required this.title,
    required this.text,
    this.failure,
    this.traceId,
    this.extra,
  });

  final IconData icon;
  final String title;
  final String text;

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
        const SizedBox(height: FidjuSpacing.md),
        Text(
          text,
          textAlign: TextAlign.center,
          style: theme.bodyLarge!.copyWith(color: FidjuColors.white),
        ),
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
class _Busy extends StatelessWidget {
  const _Busy({required this.message});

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
