import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../l10n/generated/app_localizations.dart';
import '../alert/widgets/alert_entry_button.dart';
import '../alert/widgets/alert_status_strip.dart';
import '../cancel/cancel_screen.dart';
import '../hailed/hailed_models.dart' show Landmark;
import '../hailed/hailed_failure_text.dart' show dropoffFailureText;
import '../hailed/hailed_state.dart' show DropoffStep;
import '../hailed/resumed_dropoff_controller.dart';
import '../hailed/widgets/dropoff_step.dart';
import '../hailed/widgets/hailed_parts.dart' show HailedMessage;
import '../offer/offer_format.dart';
import '../offer/offer_models.dart' show OfferPaymentMethod;
import '../payment/cash_payment_screen.dart';
import '../payment/wave_qr_availability.dart';
import '../payment/wave_qr_screen.dart';
import '../payment/widgets/cash_parts.dart' show CashPaidCard;
import '../payment/widgets/wave_parts.dart';
import '../queue/queue_screen.dart';
import '../report/widgets/report_entry.dart';
import 'ride_controller.dart';
import 'ride_format.dart';
import 'ride_models.dart';
import 'ride_state.dart';
import 'widgets/offline_strip.dart';
import 'widgets/ride_approach_map.dart';
import 'widgets/ride_button.dart';
import 'widgets/ride_scaffold.dart';

/// Écrans « Vers le passager » (course `ACCEPTEE`), « Sur place » (`SUR_PLACE`),
/// « En course » (`EN_COURSE`) et « Course terminée » (`TERMINEE`) de l'app chauffeur
/// (L1-RID-04, parties chauffeur 1 et 2).
///
/// Prend l'identifiant de la course en paramètre : la réception de `RIDE_ASSIGNED`
/// par le WebSocket, qui le donnera à l'app, vient dans une partie suivante. Ne
/// fait aucun appel réseau : tout passe par [RideController]. « Vers le passager » montre la
/// carte de la prise en charge ([RideApproachMap]). Pas de position du tricycle, de tracé ni
/// d'appel du passager : parties suivantes. L'annulation par le chauffeur (L1-RID-04) est offerte en
/// `ACCEPTEE` et `SUR_PLACE` et ouvre `CancelScreen`.
///
/// Course rendue `ANNULEE` par le cœur (passager, opérateur, autre) : « Course annulée » avec
/// l'auteur d'après le seul rôle, le repère de prise en charge en texte et « Je suis
/// disponible », qui appelle [onAvailable] sans réseau. L'écran ne se ferme pas à l'heure.
///
/// « Course terminée » mène à l'encaissement en espèces (L1-PAY-01) : le bouton
/// « Encaisser en espèces » ouvre [CashPaymentScreen]. À « Je suis disponible »,
/// l'écran d'encaissement se ferme, la course est relue et l'appelant est averti
/// par [onAvailable] pour revenir à l'état Disponible.
///
/// Course `TERMINEE` dont le mode prévu est Wave (L1-PAY-02, partie chauffeur 1) :
/// « Paiement Wave en attente » avec le montant dû et « Encaisser en espèces » (96 dp,
/// blanc), puis « Course payée » avec « Je suis disponible » quand le cœur passe la
/// course à `PAYEE`, ou un repli avec « Encaisser `montant` en espèces » :
/// « Paiement Wave refusé » (`FAILED`), « Paiement Wave abandonné » (`CANCELLED`,
/// `EXPIRED`) ou « Paiement Wave non reçu » (échéance du cœur atteinte). Le délai d'attente n'est ni écrit ni affiché : il vient du cœur.
class RideScreen extends ConsumerStatefulWidget {
  const RideScreen({
    super.key,
    required this.rideId,
    this.alreadyOpen = false,
    this.onAvailable,
    this.onCancelled,
    this.hailed = false,
    this.initialRide,
  });

  /// Course déjà relue (reprise après un redémarrage, L1-RID-04) : état initial avant la
  /// relecture de l'écran, qui la fusionne par `revision`.
  final DriverRide? initialRide;

  final String rideId;

  /// Course hélée déjà confirmée par le cœur : la confirmation de l'alerte ne nomme pas
  /// de passager (L1-SAF-01). Ne sert que tant que l'origine de la course n'est pas lue
  /// (hors réseau, réponse de création) : une origine connue du cœur prime ([isHailedOrigin]).
  final bool hailed;

  /// Vrai quand le parcours est déjà ouvert sur cette course (`RideController.begin`,
  /// course hélée rendue par le cœur) : l'écran ne la relit pas à son ouverture.
  final bool alreadyOpen;

  /// Appelé par « Je suis disponible » après l'encaissement ; sans appelant, l'écran
  /// revient seulement à « Course terminée ».
  final VoidCallback? onAvailable;

  /// Appelé quand le cœur a enregistré l'annulation de la course par le chauffeur
  /// (L1-RID-04) : l'appelant revient à Disponible avec son message. Sans appelant, la
  /// course est relue et l'écran montre son état.
  final VoidCallback? onCancelled;

  @override
  ConsumerState<RideScreen> createState() => _RideScreenState();
}

class _RideScreenState extends ConsumerState<RideScreen> with WidgetsBindingObserver {
  /// Gardé pour [dispose] : `ref` n'y est plus utilisable.
  late final RideController _controller;

  @override
  void initState() {
    super.initState();
    _controller = ref.read(rideControllerProvider.notifier);
    WidgetsBinding.instance.addObserver(this);
    // Course hélée reprise : sa destination en file (avant le redémarrage) est retrouvée dès que
    // le cœur a servi son origine, jamais pour une autre course. Fermée avec l'état du widget.
    ref.listenManual<String?>(
      rideControllerProvider.select(
        (RideState s) => s.ride?.origin == RideOrigin.hailed ? s.ride?.id : null,
      ),
      (String? previous, String? next) {
        if (next == null || widget.hailed) return;
        // Hors de la construction : un provider ne se modifie pas pendant `build`.
        scheduleMicrotask(() {
          if (mounted) unawaited(ref.read(resumedDropoffControllerProvider.notifier).attach(next));
        });
      },
      fireImmediately: true,
    );
    _open();
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    // Écran fermé : la relecture du paiement Wave s'arrête.
    _controller.stopWave();
    super.dispose();
  }

  /// En arrière-plan, la relecture du paiement Wave est suspendue ; au retour, la course
  /// est relue et la relecture reprend.
  @override
  void didChangeAppLifecycleState(AppLifecycleState lifecycle) {
    if (!mounted) return;
    final RideController controller = ref.read(rideControllerProvider.notifier);
    switch (lifecycle) {
      case AppLifecycleState.paused:
      case AppLifecycleState.hidden:
      case AppLifecycleState.detached:
        controller.suspendWave();
      case AppLifecycleState.resumed:
        controller.resumeWave();
      case AppLifecycleState.inactive:
        break;
    }
  }

  @override
  void didUpdateWidget(RideScreen oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.rideId != widget.rideId) _open();
  }

  /// Hors de la construction : un provider ne se modifie pas pendant `build`.
  void _open() {
    if (widget.alreadyOpen) return;
    scheduleMicrotask(() {
      if (mounted) {
        unawaited(
          ref
              .read(rideControllerProvider.notifier)
              .open(widget.rideId, initial: widget.initialRide),
        );
      }
    });
  }

  /// « Je suis disponible » d'un écran de paiement : il se ferme, la course est relue et
  /// l'appelant est averti.
  void _backToAvailable(BuildContext routeContext) {
    Navigator.of(routeContext).pop();
    // La course est relue : payée, elle n'offre plus l'encaissement.
    if (!mounted) return;
    unawaited(ref.read(rideControllerProvider.notifier).reload());
    widget.onAvailable?.call();
  }

  /// La porte « Signaler le passager » n'est offerte que pour une course qui n'est pas hélée
  /// ici, et dont le cœur a servi une origine connue autre que `HELEE` : une course hélée reprise
  /// après un redémarrage n'a plus le drapeau [RideScreen.hailed], mais garde son origine.
  bool _canReport(DriverRide ride) =>
      !isHailedOrigin(ride.origin, flag: widget.hailed) && ride.passengerReportable;

  /// Route de l'encaissement en espèces de la course [ride] (`TERMINEE`).
  Route<void> _cashRoute(DriverRide ride) => MaterialPageRoute<void>(
    builder: (BuildContext routeContext) => CashPaymentScreen(
      ride: ride,
      onAvailable: () => _backToAvailable(routeContext),
      // Course hélée (ou d'origine inconnue) : pas de porte « Signaler le passager ».
      canReport: _canReport(ride),
    ),
  );

  /// Route de « Paiement par Wave » (QR fixe du marchand) de la course [ride] (`TERMINEE`) :
  /// « Le passager paie en espèces » la remplace par l'encaissement en espèces.
  Route<void> _waveQrRoute(DriverRide ride) => MaterialPageRoute<void>(
    builder: (BuildContext routeContext) => WaveQrScreen(
      ride: ride,
      onAvailable: () => _backToAvailable(routeContext),
      canReport: _canReport(ride),
      onCash: () => unawaited(Navigator.of(routeContext).pushReplacement<void, void>(_cashRoute(ride))),
    ),
  );

  /// « Annuler la course » (`ACCEPTEE`) ou « Passager absent : annuler » (`SUR_PLACE`) : même
  /// écran d'annulation, avec motif obligatoire. À la fermeture de l'écran, quelle qu'en soit
  /// l'issue, la course est relue : l'écran suit son état réel.
  void _openCancel(DriverRide ride) {
    unawaited(
      openCancelScreen(context, ride, onCancelled: widget.onCancelled).then((_) {
        if (mounted) unawaited(ref.read(rideControllerProvider.notifier).reload());
      }),
    );
  }

  /// Ouvre l'encaissement en espèces de la course [ride] (`TERMINEE`).
  void _openCash(DriverRide ride) => unawaited(Navigator.of(context).push<void>(_cashRoute(ride)));

  /// Ouvre « Paiement par Wave » (QR fixe du marchand) de la course [ride] (`TERMINEE`,
  /// de toute origine, ADR 0082).
  void _openWaveQr(DriverRide ride) => unawaited(Navigator.of(context).push<void>(_waveQrRoute(ride)));

  /// « Ajouter la destination » : ouvre la liste des repères. Destination encore en file (ou file
  /// illisible) : la liste ne s'ouvre pas et le chauffeur en est averti.
  Future<void> _openDropoff(
    AppLocalizations l10n,
    ResumedDropoffController dropoffController,
  ) async {
    final ScaffoldMessengerState messenger = ScaffoldMessenger.of(context);
    final bool opened = await dropoffController.openPicker();
    if (opened || !mounted) return;
    // Double toucher : l'autre geste a déjà tranché (liste ouverte, destination refusée).
    if (ref.read(resumedDropoffControllerProvider).step != DropoffStep.queued) return;
    messenger
      ..clearSnackBars()
      ..showSnackBar(SnackBar(content: Text(l10n.hailedDropoffQueuedNote)));
  }

  /// Message « Destination non enregistrée » avec sa référence pour le support.
  Widget _dropoffRefusedMessage(AppLocalizations l10n, ResumedDropoffState dropoff) {
    final TextTheme theme = FidjuTypography.of(context);
    final String? traceId = dropoff.traceId;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: <Widget>[
        HailedMessage(
          title: l10n.hailedDropoffRefusedTitle,
          text: dropoffFailureText(l10n, dropoff.failure, reading: false),
        ),
        if (traceId != null) ...<Widget>[
          const SizedBox(height: FidjuSpacing.sm),
          Text(l10n.rideTrace(traceId), style: theme.bodySmall!.copyWith(color: FidjuColors.gray200)),
        ],
      ],
    );
  }

  /// « Ajouter la destination » : geste secondaire sous « Terminer la course ».
  Widget _addDropoffButton(
    AppLocalizations l10n,
    ResumedDropoffController dropoffController,
    bool disabled,
  ) => RideButton(
    label: l10n.hailedAddDropoff,
    icon: Icons.add,
    secondary: true,
    onPressed: disabled ? null : () => unawaited(_openDropoff(l10n, dropoffController)),
  );

  /// Course hélée reprise sans destination (L1-RID-03) : « En course », origine `HELEE` connue du
  /// cœur, aucun lieu d'arrivée. Hors de l'écran « Course hélée » (`widget.hailed`), qui gère
  /// lui-même la destination de la course qu'il a démarrée. Seule l'origine servie par le cœur
  /// compte : une origine absente ou inconnue n'ouvre pas la saisie.
  bool _canAddDropoff(DriverRide ride) =>
      !widget.hailed &&
      ride.origin == RideOrigin.hailed &&
      ride.status == RideStatus.inProgress &&
      ride.dropoffLabel == null;

  /// « Alerte » : dernier bouton, offert tant que la course est `EN_COURSE` côté cœur,
  /// y compris quand « Terminer la course » attend en file ou que son issue est incertaine.
  List<Widget> _alertWhileInProgress(DriverRide? ride) => <Widget>[
    if (ride != null && ride.status == RideStatus.inProgress)
      AlertEntryButton(
        rideId: ride.id,
        hailed: isHailedOrigin(ride.origin, flag: widget.hailed),
      ),
  ];

  @override
  Widget build(BuildContext context) {
    final RideState state = ref.watch(rideControllerProvider);
    final RideController controller = ref.read(rideControllerProvider.notifier);
    // Paiement par le QR fixe : offert seulement si le réglage du cœur est actif (ADR 0089).
    final bool waveQrOffered = ref.watch(waveQrOfferedProvider);
    final AppLocalizations l10n = AppLocalizations.of(context);
    final ResumedDropoffState dropoff = ref.watch(resumedDropoffControllerProvider);
    final ResumedDropoffController dropoffController = ref.read(
      resumedDropoffControllerProvider.notifier,
    );

    final Widget? alertStrip = alertStatusStrip(
      ref,
      canResend: state.ride?.status == RideStatus.inProgress,
    );
    Widget scaffold({
      required Widget body,
      List<Widget> actions = const <Widget>[],
      bool showOfflineStrip = true,
      bool scrollHint = false,
      String? offlineMessage,
      Widget Function(Widget? banner)? map,
    }) => RideScaffold(
      map: map,
      // Le bandeau de l'alerte prend de la place : sans indice, la carte coupée à 130 % passe
      // pour complète (charte).
      scrollHint: scrollHint || alertStrip != null,
      // L'état de l'alerte (gardée, envoyée plus tard, refusée) se lit ici même écran d'alerte
      // fermé, sans bloquer aucun geste de la course (L1-SAF-01).
      banner: stackBanners(
        alertStrip,
        state.offline && showOfflineStrip
            ? offlineMessage != null
                  // Bandeau court, sans lien : rien n'est à envoyer depuis cet écran.
                  ? RideOfflineStrip(message: offlineMessage)
                  : RideOfflineStrip(
                      message: l10n.rideOfflineBanner,
                      onSee: () => unawaited(openQueueScreen(context, fromRide: true)),
                      seeLabel: l10n.queueSee,
                      seeSemanticLabel: l10n.queueSeeSemantics,
                    )
            : null,
      ),
      body: body,
      actions: actions,
    );

    final RideAction? action = state.action;
    final DriverRide? ride = state.ride;
    // Carte de « Vers le passager » : seulement pour la course ouverte, `ACCEPTEE`, avec un
    // point lisible. Jamais le point d'une autre course.
    final RidePoint? pickupPoint =
        ride != null && ride.id == widget.rideId && ride.status == RideStatus.accepted
        ? ride.pickupPoint
        : null;
    final Widget Function(Widget? banner)? approachMap = pickupPoint == null
        ? null
        : (Widget? banner) => RideApproachMap(
            // Autre course ou autre point : nouvelle carte, l'ancienne n'est plus montrée.
            key: ValueKey<(String, RidePoint)>((ride!.id, pickupPoint)),
            pickup: pickupPoint,
            offline: state.offline,
            banner: banner,
          );
    final Widget refresh = RideButton(label: l10n.rideRefresh, onPressed: controller.reload);
    // Course gardée après un échec de lecture : « Actualiser » sous le geste principal.
    final Widget refreshSecondary = RideButton(
      label: l10n.rideRefresh,
      secondary: true,
      onPressed: controller.reload,
    );
    final Widget readFailureNotice = _Notice(
      icon: Icons.error_outline,
      title: l10n.rideLoadFailedTitle,
      text: failureText(l10n, RideFailure.unexpected),
    );

    // Saisie de la destination d'une course hélée reprise : repères, envoi (L1-RID-03).
    if (ride != null && _canAddDropoff(ride) && dropoff.rideId == ride.id) {
      final DropoffStepContent? step = dropoffStepContent(
        context,
        step: dropoff.step,
        landmarks: dropoff.landmarks,
        failure: dropoff.failure,
        traceId: dropoff.traceId,
        pill: Align(
          alignment: AlignmentDirectional.centerStart,
          child: RideStatusPill(label: l10n.rideStatusInProgress),
        ),
        onRetry: () => unawaited(dropoffController.openPicker()),
        onLater: dropoffController.close,
        onChoose: (Landmark landmark) => unawaited(dropoffController.choose(landmark)),
      );
      if (step != null) return scaffold(body: step.body, actions: step.actions);
    }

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
        // Course gardée après un échec de lecture du cœur : message et « Actualiser ».
        final bool readFailed = state.readFailed && !sending;
        // Temps d'arrivée estimé : retiré quand le cœur n'a pas répondu à la dernière lecture.
        final bool showEta = !state.offline && !state.rereadPending;
        // Course hélée reprise sans destination (L1-RID-03) : état de sa saisie.
        final bool canAddDropoff = _canAddDropoff(ride);
        final ResumedDropoffState? pending = canAddDropoff && dropoff.rideId == ride.id
            ? dropoff
            : null;
        final bool dropoffQueued = pending?.step == DropoffStep.queued;
        final Widget rideBlock = _RideBlock(
          ride: ride,
          showEta: showEta,
          dropoffLabel: dropoffQueued ? pending?.chosen?.name : null,
          dropoffNote: dropoffQueued ? l10n.hailedDropoffQueuedNote : null,
        );
        final Widget? dropoffRefused = pending?.step == DropoffStep.refused
            ? _dropoffRefusedMessage(l10n, dropoff)
            : null;
        return scaffold(
          map: approachMap,
          // La consigne de l'échec de lecture peut dépasser l'écran (texte agrandi) : indice.
          scrollHint: readFailed || dropoffRefused != null || canAddDropoff || approachMap != null,
          body: readFailed || dropoffRefused != null
              ? Column(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: <Widget>[
                    if (dropoffRefused != null) ...<Widget>[
                      dropoffRefused,
                      const SizedBox(height: FidjuSpacing.md),
                    ],
                    rideBlock,
                    if (readFailed) ...<Widget>[
                      const SizedBox(height: FidjuSpacing.xl),
                      readFailureNotice,
                    ],
                  ],
                )
              : rideBlock,
          actions: <Widget>[
            switch (ride.status) {
              RideStatus.inProgress => RideButton(
                label: sending ? l10n.rideCompleteSending : l10n.rideComplete,
                icon: Icons.flag_outlined,
                keyGesture: true,
                busy: sending,
                onPressed: sending ? null : controller.complete,
              ),
              RideStatus.onSite => RideButton(
                label: sending ? l10n.rideStartSending : l10n.rideStart,
                icon: Icons.navigation_outlined,
                busy: sending,
                onPressed: sending ? null : controller.start,
              ),
              _ => RideButton(
                label: sending ? l10n.rideArriveSending : l10n.rideArrive,
                busy: sending,
                onPressed: sending ? null : controller.arrive,
              ),
            },
            // Course hélée reprise sans destination : « Terminer la course » reste le geste
            // principal, la destination s'ajoute dessous (comme dans l'écran « Course hélée »).
            if (canAddDropoff && !dropoffQueued)
              _addDropoffButton(l10n, dropoffController, sending),
            if (readFailed) refreshSecondary,
            // Annulation par le chauffeur (L1-RID-04) : avant la prise en charge seulement,
            // jamais en `EN_COURSE`. Bouton secondaire sous le geste principal.
            if (ride.status == RideStatus.accepted || ride.status == RideStatus.onSite)
              RideButton(
                label: ride.status == RideStatus.onSite
                    ? l10n.cancelAbsentButton
                    : l10n.cancelRideButton,
                secondary: true,
                onPressed: sending ? null : () => _openCancel(ride),
              ),
            // L'alerte du chauffeur n'est offerte qu'en course (L1-SAF-01, proposition 27
            // du dossier de design) ; « Alerte » reste le dernier bouton.
            if (ride.status == RideStatus.inProgress)
              AlertEntryButton(
                rideId: ride.id,
                hailed: isHailedOrigin(ride.origin, flag: widget.hailed),
              ),
          ],
        );
      case RidePhase.queued:
        if (ride == null) return scaffold(body: const SizedBox.shrink());
        final String? readFailure = queuedReadFailureText(l10n, state.failure);
        // Rien n'a été accepté : le statut reste celui du cœur, le texte dit la suite.
        return scaffold(
          map: approachMap,
          scrollHint: approachMap != null,
          body: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: <Widget>[
              // Le statut reste celui du cœur ; la carte du lieu cède la place au message.
              _RideBlock(ride: ride, showEta: false, showCard: false),
              const SizedBox(height: FidjuSpacing.xl),
              _Notice(
                icon: Icons.schedule,
                title: switch (action) {
                  RideAction.complete => l10n.rideQueuedCompleteTitle,
                  RideAction.start => l10n.rideQueuedStartTitle,
                  _ => l10n.rideQueuedArriveTitle,
                },
                text: switch (action) {
                  RideAction.complete => l10n.rideQueuedCompleteText,
                  RideAction.start => l10n.rideQueuedStartText,
                  _ => l10n.rideQueuedArriveText,
                },
                // Une lecture qui a échoué pendant l'attente n'est qu'une indication :
                // l'attente, elle, reste affichée. Sa référence de support n'est
                // montrée qu'avec son libellé.
                failure: readFailure,
                traceId: readFailure == null ? null : state.traceId,
                extra: l10n.rideQueuedKeepOn,
              ),
            ],
          ),
          // « Terminer la course » en attente : la course est encore `EN_COURSE` côté
          // cœur, l'alerte reste offerte (L1-SAF-01).
          actions: <Widget>[refresh, ..._alertWhileInProgress(ride)],
        );
      case RidePhase.uncertain:
        return scaffold(
          body: _Notice(
            icon: Icons.help_outline,
            title: l10n.rideUncertainTitle,
            text: switch (action) {
              RideAction.complete => l10n.rideUncertainCompleteText,
              RideAction.start => l10n.rideUncertainStartText,
              _ => l10n.rideUncertainArriveText,
            },
          ),
          // « Actualiser » relit la course ; pas de nouvel envoi, qui aurait une autre clé.
          // La course peut encore être `EN_COURSE` : l'alerte reste offerte (L1-SAF-01).
          actions: <Widget>[refresh, ..._alertWhileInProgress(ride)],
        );
      case RidePhase.expired:
        if (ride == null) return scaffold(body: const SizedBox.shrink());
        return scaffold(
          map: approachMap,
          scrollHint: state.readFailed || approachMap != null,
          body: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: <Widget>[
              _RideBlock(
                ride: ride,
                showEta: !state.offline && !state.rereadPending,
                showCard: false,
              ),
              const SizedBox(height: FidjuSpacing.xl),
              _Notice(
                icon: Icons.error_outline,
                title: l10n.rideExpiredTitle,
                text: switch (action) {
                  RideAction.complete => l10n.rideExpiredCompleteText,
                  RideAction.start => l10n.rideExpiredStartText,
                  _ => l10n.rideExpiredArriveText,
                },
              ),
              if (state.readFailed) ...<Widget>[
                const SizedBox(height: FidjuSpacing.xl),
                readFailureNotice,
              ],
            ],
          ),
          // Le geste est de nouveau possible : une nouvelle action, une nouvelle clé.
          actions: <Widget>[
            switch (ride.status) {
              RideStatus.inProgress => RideButton(
                label: l10n.rideComplete,
                icon: Icons.flag_outlined,
                keyGesture: true,
                onPressed: controller.complete,
              ),
              RideStatus.onSite => RideButton(
                label: l10n.rideStart,
                icon: Icons.navigation_outlined,
                onPressed: controller.start,
              ),
              _ => RideButton(label: l10n.rideArrive, onPressed: controller.arrive),
            },
            if (state.readFailed) refreshSecondary,
            ..._alertWhileInProgress(ride),
          ],
        );
      case RidePhase.refused:
        // Course hélée reprise sans destination, que le cœur refuse de terminer (`422
        // DROPOFF_REQUIRED`) : le texte propose d'ajouter la destination, le geste est offert
        // (L1-RID-03, décision du 6 décembre 2026, option A, #541).
        final bool dropoffMissing =
            state.failure == RideFailure.dropoffRequired && ride != null && _canAddDropoff(ride);
        // La destination envoyée a été refusée par le cœur : le message le dit au-dessus du refus ;
        // encore en file, la légende dit où elle est.
        final bool sameRide = ride != null && dropoff.rideId == ride.id;
        final bool dropoffNotSaved =
            dropoffMissing && sameRide && dropoff.step == DropoffStep.refused;
        final bool dropoffWaiting =
            dropoffMissing && sameRide && dropoff.step == DropoffStep.queued;
        final Widget refusal = _Notice(
          icon: Icons.error_outline,
          title: l10n.rideRefusedTitle,
          text: dropoffMissing ? l10n.hailedDropoffRequired : failureText(l10n, state.failure),
          traceId: state.traceId,
        );
        return scaffold(
          scrollHint: dropoffMissing || dropoffNotSaved || dropoffWaiting,
          body: dropoffNotSaved || dropoffWaiting
              ? Column(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: <Widget>[
                    if (dropoffNotSaved)
                      _dropoffRefusedMessage(l10n, dropoff)
                    else
                      HailedMessage(text: l10n.hailedDropoffQueuedNote),
                    const SizedBox(height: FidjuSpacing.md),
                    refusal,
                  ],
                )
              : refusal,
          actions: <Widget>[
            if (dropoffMissing) ...<Widget>[
              // Geste principal : la destination manque, « Actualiser » passe dessous.
              RideButton(
                label: l10n.hailedAddDropoff,
                icon: Icons.add,
                onPressed: () => unawaited(_openDropoff(l10n, dropoffController)),
              ),
              refreshSecondary,
              // La course est encore `EN_COURSE` : « Alerte » reste le dernier bouton.
              ..._alertWhileInProgress(ride),
            ] else
              refresh,
          ],
        );
      case RidePhase.completed:
        if (ride == null) return scaffold(body: const SizedBox.shrink());
        final RideWaveStage? wave = ride.status == RideStatus.completed ? state.waveStage : null;
        if (wave != null) {
          // Paiement Wave d'une course TERMINEE (L1-PAY-02) : le texte « sans réseau »
          // de la carte remplace le bandeau, l'encaissement en espèces reste le seul geste.
          final int? due = ride.amountDueXof;
          final String? dueText = due == null ? null : l10n.offerAmountValue(formatXof(due));
          final bool waiting = wave == RideWaveStage.waiting;
          // Relecture arrêtée par un refus du cœur : le message et « Actualiser » remplacent
          // l'indication « Pas de réseau », l'encaissement reste offert à la même place.
          final bool stopped = state.waveReadStopped;
          return scaffold(
            showOfflineStrip: false,
            // Carte avec son message et trois boutons peuvent dépasser l'écran (texte agrandi) : indice.
            scrollHint: stopped,
            body: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: <Widget>[
                Align(
                  alignment: AlignmentDirectional.centerStart,
                  child: RideStatusPill(label: l10n.rideStatusCompleted, light: true),
                ),
                const SizedBox(height: FidjuSpacing.lg),
                WavePaymentCard(
                  waiting: waiting,
                  title: switch (wave) {
                    RideWaveStage.waiting => l10n.waveWaitingTitle,
                    RideWaveStage.refused => l10n.waveRefusedTitle,
                    RideWaveStage.abandoned => l10n.waveAbandonedTitle,
                    RideWaveStage.notReceived => l10n.waveNotReceivedTitle,
                  },
                  amountLabel: l10n.offerAmountLabel,
                  amount: dueText,
                  text: waiting ? l10n.waveWaitingText : l10n.waveCashText,
                  // Hors attente, la consigne n'affirme rien sur le paiement.
                  offlineHint: state.offline && !stopped
                      ? (waiting ? l10n.waveWaitingOffline : l10n.waveFallbackOffline)
                      : null,
                  // Le message reprend les textes de la lecture impossible (comme `readFailureNotice`).
                  // Texte de la cause : session, accès, course introuvable, réseau ou lecture.
                  stoppedTitle: stopped ? l10n.rideLoadFailedTitle : null,
                  stoppedText: stopped ? failureText(l10n, state.waveStopCause) : null,
                  // « Non reçu » : le bouton d'encaissement porte le montant sur plusieurs lignes.
                  compactAmount: stopped && wave == RideWaveStage.notReceived,
                ),
              ],
            ),
            actions: <Widget>[
              if (waiting)
                // Attente : blanc, 96 dp (ADR 0058), pour ne pas passer pour le geste principal.
                RideButton(
                  label: l10n.rideCollectCash,
                  icon: Icons.payments_outlined,
                  keyGesture: true,
                  light: true,
                  onPressed: () => _openCash(ride),
                )
              else
                RideButton(
                  label: dueText == null ? l10n.rideCollectCash : l10n.waveCollectAmount(dueText),
                  icon: Icons.payments_outlined,
                  keyGesture: true,
                  onPressed: () => _openCash(ride),
                ),
              // La déclaration « payé par Wave » est offerte pendant l'attente du paiement en
              // ligne comme après son échec (ADR 0082) : la déclaration l'annule côté cœur.
              // Réglage du cœur inactif (ADR 0089) : aucune entrée, « Encaisser en espèces » reste seul.
              if (due != null && waveQrOffered)
                RideButton(
                  label: l10n.waveQrTitle,
                  icon: Icons.qr_code_2,
                  secondary: true,
                  onPressed: () => _openWaveQr(ride),
                ),
              if (stopped) refreshSecondary,
            ],
          );
        }
        if (ride.status == RideStatus.paid && state.paidAfterWait) {
          // Le paiement attendu est arrivé : « Course payée », puis retour à Disponible.
          final int? due = ride.amountDueXof;
          return scaffold(
            body: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: <Widget>[
                Align(
                  alignment: AlignmentDirectional.centerStart,
                  child: RideStatusPill(label: l10n.rideStatusPaid, paid: true),
                ),
                const SizedBox(height: FidjuSpacing.lg),
                CashPaidCard(
                  title: l10n.cashPaidTitle,
                  amount: due == null ? null : l10n.offerAmountValue(formatXof(due)),
                ),
              ],
            ),
            actions: <Widget>[
              if (widget.onAvailable != null)
                RideButton(label: l10n.cashAvailable, onPressed: widget.onAvailable),
              // « Course payée » d'une course d'un passager : porte secondaire, sous « Je suis
              // disponible » (L1-SAF-02). Jamais pour une course hélée.
              if (widget.onAvailable != null && _canReport(ride))
                ReportPaidEntry(rideId: ride.id, pickupLabel: ride.pickupLabel),
            ],
          );
        }
        return scaffold(
          body: _CompletedBlock(ride: ride),
          actions: <Widget>[
            // Course PAYEE : rien à encaisser, aucun geste.
            if (ride.status == RideStatus.completed)
              RideButton(
                label: l10n.rideCollectCash,
                icon: Icons.payments_outlined,
                keyGesture: true,
                onPressed: () => _openCash(ride),
              ),
            // Choix du mode (maquette 01) : Wave par le QR fixe, pour toute origine. Le
            // paiement « une partie par Wave » n'est pas proposé (contrat non écrit).
            // Réglage du cœur inactif (ADR 0089) : le bouton n'est pas offert, « Encaisser en
            // espèces » (geste clé) reste seul.
            if (waveQrOffered && ride.status == RideStatus.completed && ride.amountDueXof != null)
              RideButton(
                label: l10n.waveQrTitle,
                icon: Icons.qr_code_2,
                light: true,
                onPressed: () => _openWaveQr(ride),
              ),
          ],
        );
      case RidePhase.closed:
        if (ride != null && ride.status == RideStatus.cancelled) {
          // Course annulée par le passager ou l'opérateur (L1-RID-04, proposition 60 du design) :
          // un seul geste, « Je suis disponible ». Le geste est local : il ne demande pas de
          // réseau, d'où le bandeau « Hors réseau » seul.
          return scaffold(
            offlineMessage: l10n.rideCancelledOffline,
            body: _CancelledBlock(ride: ride),
            actions: <Widget>[
              if (widget.onAvailable != null)
                RideButton(label: l10n.cashAvailable, onPressed: widget.onAvailable),
            ],
          );
        }
        return scaffold(
          body: _Notice(
            icon: Icons.info_outline,
            title: l10n.rideClosedOtherTitle,
            text: l10n.rideClosedOtherText,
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
  RideFailure.dropoffRequired => l10n.rideFailureDropoffRequired,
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
  const _RideBlock({
    required this.ride,
    required this.showEta,
    this.showCard = true,
    this.dropoffLabel,
    this.dropoffNote,
  });

  /// Lieu d'arrivée enregistré sur le téléphone, pas encore accepté par le cœur : affiché tant
  /// que la course n'en porte pas (course hélée reprise, L1-RID-03).
  final String? dropoffLabel;

  /// Légende sous le lieu d'arrivée (destination enregistrée sur le téléphone).
  final String? dropoffNote;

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
    final bool inProgress = ride.status == RideStatus.inProgress;
    final int? eta = ride.pickupEtaSeconds;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: <Widget>[
        Align(
          alignment: AlignmentDirectional.centerStart,
          child: RideStatusPill(
            label: inProgress
                ? l10n.rideStatusInProgress
                : onSite
                ? l10n.rideStatusOnSite
                : l10n.rideStatusToPassenger,
          ),
        ),
        if (showCard) const SizedBox(height: FidjuSpacing.lg),
        if (showCard && inProgress)
          ..._inProgressCards(context, ride, dropoffLabel: dropoffLabel, dropoffNote: dropoffNote),
        if (showCard && !inProgress)
          RideDarkCard(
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

/// Cartes de « En course » (maquette `c_encourse`, sans la carte géographique ni la
/// distance restante, qui viennent avec la navigation) : arrivée, puis montant dû et
/// mode de paiement.
List<Widget> _inProgressCards(
  BuildContext context,
  DriverRide ride, {
  String? dropoffLabel,
  String? dropoffNote,
}) {
  final AppLocalizations l10n = AppLocalizations.of(context);
  final TextTheme theme = FidjuTypography.of(context);
  return <Widget>[
    RideDarkCard(
      children: <Widget>[
        Text(l10n.rideDropoffTitle, style: theme.bodySmall!.copyWith(color: FidjuColors.gray200)),
        const SizedBox(height: FidjuSpacing.xs),
        Text(
          ride.dropoffLabel ?? dropoffLabel ?? l10n.rideDropoffUnknown,
          style: theme.headlineLarge!.copyWith(color: FidjuColors.white),
        ),
        if (dropoffNote != null) ...<Widget>[
          const SizedBox(height: FidjuSpacing.xs),
          Text(dropoffNote, style: theme.bodyMedium!.copyWith(color: FidjuColors.gray200)),
        ],
      ],
    ),
    const SizedBox(height: FidjuSpacing.md),
    _AmountTiles(ride: ride, showAfterRide: true),
  ];
}

/// Montant dû (tel que servi par le cœur) et mode de paiement, en deux cartes ; elles
/// s'empilent quand le texte est agrandi. La légende « après la course » n'est portée
/// que par l'étape « En course » ([showAfterRide]).
class _AmountTiles extends StatelessWidget {
  const _AmountTiles({required this.ride, this.showAfterRide = false});

  final DriverRide ride;

  /// Légende « après la course » sous le mode de paiement (étape « En course » seulement).
  final bool showAfterRide;

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final int? amount = ride.amountDueXof;
    final String? payment = switch (ride.paymentMethod) {
      OfferPaymentMethod.wave => l10n.offerPaymentWave,
      OfferPaymentMethod.orangeMoney => l10n.offerPaymentOrangeMoney,
      OfferPaymentMethod.cash => l10n.offerPaymentCash,
      null => null,
    };
    if (amount == null && payment == null) return const SizedBox.shrink();
    final bool stacked = MediaQuery.textScalerOf(context).scale(1) > 1.15;
    final Widget? amountTile = amount == null
        ? null
        : _Tile(label: l10n.offerAmountLabel, value: l10n.offerAmountValue(formatXof(amount)));
    final Widget? paymentTile = payment == null
        ? null
        : _Tile(
            label: l10n.offerPaymentLabel,
            value: payment,
            caption: showAfterRide ? l10n.offerPaymentAfterRide : null,
          );
    if (stacked) {
      return Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: <Widget>[
          ?amountTile,
          if (amountTile != null && paymentTile != null) const SizedBox(height: FidjuSpacing.md),
          ?paymentTile,
        ],
      );
    }
    return Row(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: <Widget>[
        if (amountTile != null) Expanded(child: amountTile),
        if (amountTile != null && paymentTile != null) const SizedBox(width: FidjuSpacing.md),
        if (paymentTile != null) Expanded(child: paymentTile),
      ],
    );
  }
}

class _Tile extends StatelessWidget {
  const _Tile({required this.label, required this.value, this.caption});

  final String label;
  final String value;
  final String? caption;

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
            Text(value, style: theme.headlineLarge!.copyWith(color: FidjuColors.white)),
            if (caption != null)
              Text(caption!, style: theme.bodyMedium!.copyWith(color: FidjuColors.gray200)),
          ],
        ),
      ),
    );
  }
}

/// « Course terminée » : le cœur a accepté la fin de course. Le montant dû est celui
/// qu'il a servi ; l'encaissement en espèces s'ouvre par le bouton de l'écran.
class _CompletedBlock extends StatelessWidget {
  const _CompletedBlock({required this.ride});

  final DriverRide ride;

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final TextTheme theme = FidjuTypography.of(context);
    final bool paid = ride.status == RideStatus.paid;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: <Widget>[
        Align(
          alignment: AlignmentDirectional.centerStart,
          child: paid
              ? RideStatusPill(label: l10n.rideStatusPaid, paid: true)
              : RideStatusPill(label: l10n.rideStatusCompleted, light: true),
        ),
        const SizedBox(height: FidjuSpacing.lg),
        // Course PAYEE (montant dû nul, ou encaissement déjà fait) : rien à encaisser,
        // pas de montant à réclamer.
        if (!paid) ...<Widget>[
          _AmountTiles(ride: ride),
          const SizedBox(height: FidjuSpacing.md),
        ],
        RideDarkCard(
          children: <Widget>[
            ExcludeSemantics(
              child: Icon(
                paid ? Icons.check_circle_outline : Icons.flag_outlined,
                size: 36,
                color: FidjuColors.yellow,
              ),
            ),
            const SizedBox(height: FidjuSpacing.sm),
            Semantics(
              liveRegion: true,
              child: Text(
                paid ? l10n.ridePaidText : l10n.rideCompletedText,
                style: theme.bodyLarge!.copyWith(color: FidjuColors.white),
              ),
            ),
          ],
        ),
      ],
    );
  }
}

/// « Course annulée » par le passager ou l'opérateur (charte, gabarit « course » : carte blanche
/// sans couleur d'état). Pastille grise « Annulée », icône à croix sur disque noir doublée du
/// titre, la phrase qui dit qui a annulé, un filet, puis le repère de prise en charge en texte.
///
/// Ni position ni épingle du passager, ni motif, ni référence de course, ni rouge. L'auteur ne
/// vient que de `cancelledBy.role` : tout autre rôle, ou un rôle inconnu, garde « Cette course a
/// été annulée. ».
class _CancelledBlock extends StatelessWidget {
  const _CancelledBlock({required this.ride});

  final DriverRide ride;

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final TextTheme theme = FidjuTypography.of(context);
    final String who = switch (ride.cancelledBy) {
      RideCancelAuthor.passenger => l10n.rideCancelledByPassenger,
      RideCancelAuthor.operator => l10n.rideCancelledByOperator,
      null => l10n.rideClosedCancelledText,
    };
    final String? place = ride.pickupLabel;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: <Widget>[
        Align(
          alignment: AlignmentDirectional.centerStart,
          child: RideStatusPill(label: l10n.rideStatusCancelled, muted: true, live: false),
        ),
        const SizedBox(height: FidjuSpacing.lg),
        DecoratedBox(
          decoration: BoxDecoration(
            color: FidjuColors.white,
            borderRadius: BorderRadius.circular(FidjuRadii.card),
          ),
          child: Padding(
            padding: const EdgeInsets.all(FidjuSpacing.lg),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: <Widget>[
                // Titre et phrase de l'auteur : une seule région vive, lue d'un trait.
                Semantics(
                  container: true,
                  liveRegion: true,
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.stretch,
                    children: <Widget>[
                      Row(
                        children: <Widget>[
                          const ExcludeSemantics(
                            child: DecoratedBox(
                              decoration: BoxDecoration(
                                color: FidjuColors.black,
                                shape: BoxShape.circle,
                              ),
                              child: SizedBox.square(
                                dimension: 48,
                                child: Icon(Icons.close, size: 28, color: FidjuColors.white),
                              ),
                            ),
                          ),
                          const SizedBox(width: FidjuSpacing.mdPlus),
                          Expanded(
                            child: Text(
                              l10n.rideClosedCancelledTitle,
                              style: theme.headlineLarge!.copyWith(
                                color: FidjuColors.black,
                                fontSize: 30,
                                fontWeight: FontWeight.w800,
                                height: 1.1,
                              ),
                            ),
                          ),
                        ],
                      ),
                      const SizedBox(height: FidjuSpacing.md),
                      Text(
                        who,
                        style: theme.bodyLarge!.copyWith(
                          color: FidjuColors.black,
                          fontSize: 21,
                          fontWeight: FontWeight.w700,
                          height: 1.3,
                        ),
                      ),
                    ],
                  ),
                ),
                if (place != null) ...<Widget>[
                  const SizedBox(height: FidjuSpacing.md),
                  const Divider(height: 2, thickness: 2, color: FidjuColors.gray200),
                  const SizedBox(height: FidjuSpacing.md),
                  Text(
                    l10n.rideCancelledPickup(place),
                    style: theme.bodyLarge!.copyWith(
                      color: FidjuColors.black,
                      fontSize: 18,
                      fontWeight: FontWeight.w600,
                      height: 1.35,
                    ),
                  ),
                ],
              ],
            ),
          ),
        ),
      ],
    );
  }
}

/// Pastille du statut (jaune, blanche, grise « Annulée » ou verte « Payée »), avec son point
/// (maquette).
class RideStatusPill extends StatelessWidget {
  const RideStatusPill({
    super.key,
    required this.label,
    this.light = false,
    this.paid = false,
    this.muted = false,
    this.live = true,
  });

  final String label;

  /// Région vive pour le lecteur d'écran. Faux sur « Course annulée » : le titre et la phrase de
  /// l'auteur forment déjà la seule annonce de l'écran.
  final bool live;

  /// Pastille grise « Annulée » (signalement après l'annulation, proposition 58 du design).
  final bool muted;

  /// Pastille verte « Payée » (charte, paiement et encaissement).
  final bool paid;

  /// Pastille blanche de « Course terminée » (charte, paiement et encaissement).
  final bool light;

  @override
  Widget build(BuildContext context) => Semantics(
    liveRegion: live,
    container: true,
    child: DecoratedBox(
      decoration: BoxDecoration(
        color: paid
            ? FidjuColors.green
            : muted
            ? FidjuColors.gray200
            : light
            ? FidjuColors.white
            : FidjuColors.yellow,
        borderRadius: BorderRadius.circular(FidjuRadii.dialog * 2),
      ),
      child: Padding(
        padding: const EdgeInsets.symmetric(horizontal: FidjuSpacing.lg, vertical: FidjuSpacing.sm),
        child: Row(
          mainAxisSize: MainAxisSize.min,
          children: <Widget>[
            ExcludeSemantics(
              child: SizedBox.square(
                dimension: 12,
                child: DecoratedBox(
                  decoration: BoxDecoration(
                    color: paid ? FidjuColors.white : FidjuColors.black,
                    shape: BoxShape.circle,
                  ),
                ),
              ),
            ),
            const SizedBox(width: FidjuSpacing.sm),
            Flexible(
              child: Text(
                label,
                style: FidjuTypography.of(context).labelLarge!.copyWith(color: paid ? FidjuColors.white : FidjuColors.black),
              ),
            ),
          ],
        ),
      ),
    ),
  );
}

/// Carte sombre du panneau (`#262626`, comme le bandeau hors réseau).
class RideDarkCard extends StatelessWidget {
  const RideDarkCard({super.key, required this.children});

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
