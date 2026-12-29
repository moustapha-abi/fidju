import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../l10n/generated/app_localizations.dart';
import '../alert/widgets/alert_status_strip.dart';
import '../hailed/hailed_controller.dart';
import '../hailed/hailed_screen.dart';
import '../hailed/hailed_state.dart';
import '../offer/offer_host.dart';
import '../offer/widgets/offer_outcome_notice.dart';
import '../payment/widgets/cash_queued_reminder_card.dart';
import '../payment/widgets/wave_qr_refused_notice_card.dart';
import '../queue/queue_screen.dart';
import '../report/lost_report.dart';
import '../report/widgets/lost_report_card.dart';
import '../report/widgets/report_entry.dart';
import '../tracking/position_problem_view.dart';
import '../tracking/tracking_providers.dart';
import 'available_network.dart';
import 'close_controller.dart';
import 'close_gateway.dart';
import 'close_screen.dart';
import 'close_state.dart';
import 'identity/connected_driver_controller.dart';
import 'service_controller.dart';
import 'service_format.dart';
import 'service_state.dart';
import 'shift_models.dart';
import 'widgets/connected_driver_line.dart';
import 'widgets/day_counters_view.dart';
import 'widgets/odometer_input.dart';
import 'widgets/offline_strip.dart';
import 'widgets/planning_section.dart';
import 'widgets/service_button.dart';
import 'widgets/service_notice.dart';
import 'widgets/service_scaffold.dart';
import 'widgets/tricycle_icon.dart';

/// Parcours d'ouverture du service de l'app chauffeur : accueil « Hors service »,
/// contrôle avant service, kilométrage, puis « Disponible » (L1-DRV-01, partie
/// ouverture). Ne fait aucun appel réseau : tout passe par [ServiceController].
class ServiceScreen extends ConsumerWidget {
  const ServiceScreen({super.key});

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final ServiceState state = ref.watch(serviceControllerProvider);
    final ServiceController controller = ref.read(serviceControllerProvider.notifier);
    final AppLocalizations l10n = AppLocalizations.of(context);
    // Dès qu'une fermeture est en cours (saisie, attente, refus, récapitulatif),
    // son parcours remplace l'écran « Disponible ».
    final CloseState close = ref.watch(closeControllerProvider);
    if (close.phase != ClosePhase.idle) return const CloseShiftView();
    // Dès qu'une course hélée est commencée (position, envoi, attente, en course),
    // son parcours remplace l'écran « Disponible ».
    final HailedState hailed = ref.watch(hailedControllerProvider);
    if (hailed.phase != HailedPhase.idle) return const HailedView();
    // Position introuvable ou localisation coupée : exception de l'écran « Disponible »
    // (service ouvert, aucune course). `null` quand le suivi n'est pas fourni par l'app.
    final PositionProblem? positionProblem = ref.watch(positionProblemProvider).value;
    // Signalement resté sans suite, écrit sur « Disponible » (proposition 66).
    final LostReport? lostReport = ref.watch(lostReportProvider);
    // « Disponible » dit la coupure (charte) ; lu seulement quand cet écran est affiché.
    final bool availableOffline =
        state.phase == ServicePhase.available && ref.watch(availableOnlineProvider).value == false;

    // Service non lu (coupure au démarrage) : aucun véhicule affiché, rien n'est lu.
    final bool serviceUnread = state.phase == ServicePhase.offDuty && state.contextUnavailable;
    final VehicleInfo? vehicle = serviceUnread ? null : state.shift?.vehicle ?? state.context.tablet.vehicle;
    // Jamais de texte de remplacement : sans véhicule lu, le côté droit reste vide.
    final String? vehicleTitle = vehicle == null
        ? null
        : vehicle.fleetNumber != null
        ? l10n.serviceHeaderVehicleFleet(vehicle.fleetNumber!)
        : vehicle.plateNumber;
    final String? vehicleSubtitle = vehicle?.fleetNumber == null ? null : vehicle!.plateNumber;

    // Alerte restée dans la file ou refusée après la course : lue aussi sur « Disponible ».
    final Widget? alertStrip = alertStatusStrip(ref);
    Widget scaffold({
      required Widget body,
      List<Widget> actions = const <Widget>[],
      bool dark = false,
      bool offlineBanner = false,
      bool scrollHint = false,
      bool tightBody = false,
    }) => ServiceScaffold(
      vehicleTitle: vehicleTitle,
      vehicleSubtitle: vehicleSubtitle,
      body: body,
      actions: actions,
      dark: dark,
      scrollHint: scrollHint,
      tightBody: tightBody,
      banner: stackBanners(
        alertStrip,
        offlineBanner
            ? OfflineStrip(
                message: l10n.serviceOfflineBanner,
                onSee: () => unawaited(openQueueScreen(context)),
                seeLabel: l10n.queueSee,
                seeSemanticLabel: l10n.queueSeeSemantics,
              )
            : null,
      ),
    );

    final Widget screen = switch (state.phase) {
      ServicePhase.loading || ServicePhase.sending => scaffold(
        offlineBanner: state.contextUnavailable,
        body: Padding(
          padding: const EdgeInsets.only(top: FidjuSpacing.xxxl),
          child: Center(
            child: ServiceBusy(
              message: state.phase == ServicePhase.sending ? l10n.serviceSending : l10n.serviceLoading,
            ),
          ),
        ),
      ),
      ServicePhase.loadFailed => scaffold(
        body: ServiceNotice(
          icon: Icons.error_outline,
          iconColor: FidjuColors.red,
          title: l10n.serviceLoadFailedTitle,
          text: loadFailureText(l10n, state),
          traceId: state.traceId,
        ),
        // Relecture seulement : jamais une nouvelle ouverture. « Me déconnecter » reste
        // toujours possible : le chauffeur n'est jamais bloqué sur cet écran.
        actions: <Widget>[
          ServiceButton(label: l10n.serviceRefresh, onPressed: controller.reload),
          ServiceButton(
            label: l10n.serviceSignOut,
            kind: ServiceButtonKind.secondary,
            icon: Icons.logout,
            // Confirmation d'abord : se déconnecter ne ferme pas le service ; un échec
            // de la fin de session est dit, jamais avalé.
            onPressed: () => unawaited(_confirmSignOut(context, ref)),
          ),
        ],
      ),
      ServicePhase.uncertain => scaffold(
        body: ServiceNotice(
          icon: Icons.help_outline,
          iconColor: FidjuColors.black,
          title: l10n.serviceUncertainTitle,
          text: l10n.serviceUncertainText,
        ),
        // « Actualiser » relit le service (getCurrentShift) ; pas de « Réessayer »,
        // qui lancerait une seconde ouverture avec une nouvelle clé.
        actions: <Widget>[
          ServiceButton(label: l10n.serviceRefresh, onPressed: controller.reload),
        ],
      ),
      ServicePhase.offDuty => _offDuty(context, ref, state, controller, scaffold),
      ServicePhase.checklist => _checklist(context, state, controller, scaffold),
      ServicePhase.odometer => _odometer(context, state, controller, scaffold),
      ServicePhase.odometerWarning => _warning(context, state, controller, scaffold),
      ServicePhase.queued => scaffold(
        // Rien n'a été envoyé : le bandeau dit l'état du réseau, le texte dit la suite.
        offlineBanner: true,
        body: ServiceNotice(
          icon: Icons.schedule,
          iconColor: FidjuColors.black,
          title: l10n.serviceQueuedTitle,
          text: l10n.serviceQueuedText,
          extra: l10n.serviceQueuedKeepOn,
        ),
        actions: <Widget>[
          ServiceButton(label: l10n.serviceRefresh, onPressed: controller.reload),
        ],
      ),
      ServicePhase.expired => scaffold(
        body: ServiceNotice(
          icon: Icons.error_outline,
          iconColor: FidjuColors.red,
          title: l10n.serviceExpiredTitle,
          text: l10n.serviceExpiredText,
        ),
        // Rien n'est en attente : le geste est de recommencer la prise de service.
        actions: <Widget>[
          ServiceButton(label: l10n.serviceStart, onPressed: controller.startOpening),
        ],
      ),
      ServicePhase.refused => scaffold(
        body: ServiceNotice(
          icon: Icons.error_outline,
          iconColor: FidjuColors.red,
          title: l10n.serviceRefusedTitle,
          text: failureText(l10n, state),
          traceId: state.traceId,
        ),
        // Refus définitif : « Retour » est le geste principal, « Réessayer » reste en
        // secondaire. Service déjà ouvert : « Actualiser » le retrouve.
        actions: <Widget>[
          if (state.failure == ServiceFailure.shiftAlreadyOpen) ...<Widget>[
            ServiceButton(label: l10n.serviceRefresh, onPressed: controller.reload),
            ServiceButton(
              label: l10n.serviceBack,
              kind: ServiceButtonKind.secondary,
              onPressed: controller.cancelOpening,
            ),
          ] else ...<Widget>[
            ServiceButton(label: l10n.serviceBack, onPressed: controller.cancelOpening),
            ServiceButton(
              label: l10n.serviceRetry,
              kind: ServiceButtonKind.secondary,
              onPressed: controller.retryAfterRefusal,
            ),
          ],
        ],
      ),
      ServicePhase.available => _AttachClose(
        // Retrouve une fermeture restée en file avant un redémarrage.
        shift: state.shift,
        // Une course proposée ou acceptée remplace Disponible ; un message de fin de
        // proposition s'y écrit seul, puis disparaît (L1-DSP-01). Un problème de position
        // remplace Disponible en plein écran, mais une proposition passe devant.
        child: OfferHost(
          available: (BuildContext hostContext, String? notice, Widget? loadFailure) =>
              positionProblem != null
              ? PositionProblemView(
                  problem: positionProblem,
                  vehicleTitle: vehicleTitle,
                  vehicleSubtitle: vehicleSubtitle,
                )
              : _available(
                  hostContext,
                  state,
                  vehicleTitle ?? '',
                  scaffold,
                  () {
                    final Shift? open = state.shift;
                    if (open != null) ref.read(closeControllerProvider.notifier).start(open);
                  },
                  () => unawaited(ref.read(hailedControllerProvider.notifier).start()),
                  notice,
                  loadFailure,
                  lostReport,
                  offline: availableOffline,
                ),
        ),
      ),
    };

    // Le geste « retour » du système recule d'une étape ; il ne ferme jamais
    // l'app au milieu de l'ouverture et n'envoie rien.
    final bool inFlow =
        state.phase == ServicePhase.checklist ||
        state.phase == ServicePhase.odometer ||
        state.phase == ServicePhase.odometerWarning ||
        state.phase == ServicePhase.refused;
    return PopScope(
      canPop: !inFlow,
      onPopInvokedWithResult: (bool didPop, Object? result) {
        if (didPop) return;
        if (state.phase == ServicePhase.odometerWarning) {
          controller.correctOdometer();
        } else {
          controller.cancelOpening();
        }
      },
      child: screen,
    );
  }
}

/// Texte du dernier refus ou échec, d'après le fichier de traduction.
String failureText(AppLocalizations l10n, ServiceState state) {
  final int? last = state.context.tablet.lastOdometerKm;
  return switch (state.failure) {
    ServiceFailure.odometerMissing => l10n.serviceFailureOdometerMissing,
    ServiceFailure.odometerInvalid =>
      last == null
          ? l10n.serviceFailureOdometerInvalidUnknown
          : l10n.serviceFailureOdometerInvalid(formatKmWithUnit(last)),
    ServiceFailure.shiftAlreadyOpen => l10n.serviceFailureShiftAlreadyOpen,
    ServiceFailure.vehicleInShift => l10n.serviceFailureVehicleInShift,
    ServiceFailure.vehicleNotAvailable => l10n.serviceFailureVehicleNotAvailable,
    ServiceFailure.tabletNotAssociated => l10n.serviceFailureTabletNotAssociated,
    ServiceFailure.tabletRefused => l10n.serviceFailureTabletRefused,
    ServiceFailure.accountDisabled => l10n.serviceFailureAccountDisabled,
    ServiceFailure.sessionRequired => l10n.serviceFailureSessionRequired,
    ServiceFailure.refused => l10n.serviceFailureRefused,
    // Hors d'un refus du cœur, l'état est incertain : on n'affirme pas « refusé ».
    ServiceFailure.unexpected || null => l10n.serviceUncertainText,
  };
}

/// Texte d'un échec de lecture au démarrage : jamais « le serveur a refusé
/// l'ouverture », la lecture n'est pas une ouverture.
String loadFailureText(AppLocalizations l10n, ServiceState state) => switch (state.failure) {
  ServiceFailure.tabletRefused => l10n.serviceFailureTabletRefused,
  ServiceFailure.accountDisabled => l10n.serviceFailureAccountDisabled,
  ServiceFailure.sessionRequired => l10n.serviceFailureSessionRequired,
  ServiceFailure.tabletNotAssociated => l10n.serviceFailureTabletNotAssociated,
  _ => l10n.serviceLoadFailedText,
};

typedef _ScaffoldBuilder =
    Widget Function({
      required Widget body,
      List<Widget> actions,
      bool dark,
      bool offlineBanner,
      bool scrollHint,
      bool tightBody,
    });

Widget _offDuty(
  BuildContext context,
  WidgetRef ref,
  ServiceState state,
  ServiceController controller,
  _ScaffoldBuilder scaffold,
) {
  final AppLocalizations l10n = AppLocalizations.of(context);
  final TextTheme text = FidjuTypography.of(context);
  if (state.contextUnavailable) return _offDutyUnread(context, ref, controller, scaffold);
  // Sans véhicule associé (lecture réussie), le cœur refuserait l'ouverture.
  final bool noVehicle = state.context.tablet.vehicle == null;
  // Session ouverte, dite au-dessus des boutons (issue #837) ; rien tant que le nom est inconnu.
  final String? driver = ref.watch(connectedDriverProvider);
  return scaffold(
    // Le planning peut dépasser 360 × 800 dp : l'indice « il y a la suite » s'affiche alors.
    scrollHint: true,
    body: Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: <Widget>[
        Container(
          padding: const EdgeInsets.all(FidjuSpacing.lg),
          decoration: BoxDecoration(
            color: FidjuColors.gray50,
            borderRadius: BorderRadius.circular(FidjuRadii.card),
            border: Border.all(color: FidjuColors.gray200, width: 2),
          ),
          child: Row(
            children: <Widget>[
              const ExcludeSemantics(child: Icon(Icons.power_settings_new, size: 32)),
              const SizedBox(width: FidjuSpacing.md),
              Expanded(
                child: Semantics(
                  header: true,
                  child: Text(l10n.serviceOffDutyTitle, style: text.headlineLarge),
                ),
              ),
            ],
          ),
        ),
        const SizedBox(height: FidjuSpacing.lg),
        ReasonLine(text: l10n.serviceOffDutyPosition),
        const SizedBox(height: FidjuSpacing.lg),
        // Planning du chauffeur (L1-DRV-04) : lu par son propre contrôleur, il n'ajoute
        // aucun état à l'ouverture du service.
        // La consigne « Touchez « Prendre mon service »… » est retirée : elle répétait le
        // bouton et cachait « Actualiser le planning » sans réseau (relecture design).
        const PlanningSection(),
        const ConnectedDriverRefresh(),
      ],
    ),
    actions: <Widget>[
      if (driver != null) ConnectedDriverLine(name: driver),
      if (noVehicle) ReasonLine(text: l10n.serviceStartDisabledNoVehicle),
      ServiceButton(
        label: l10n.serviceStart,
        onPressed: noVehicle ? null : () => unawaited(_start(context, controller)),
      ),
      // « Ce n'est pas moi » : le téléphone est resté sur la session d'un autre chauffeur ;
      // même fin de session confirmée que « Me déconnecter » (aucun service n'est ouvert ici).
      ServiceButton(
        label: l10n.servicePlanningNotMe,
        kind: ServiceButtonKind.secondary,
        onPressed: () => unawaited(_confirmSignOut(context, ref, notMe: true)),
      ),
    ],
  );
}

/// Accueil quand le service n'a pas pu être lu après une coupure au démarrage (option B,
/// proposition 63). Le service peut être déjà ouvert : ni « Hors service », ni rappel de
/// position, ni consigne d'ouverture. « Prendre mon service » reste offert (ADR 0014,
/// point 4) ; « Actualiser » relit le service, qui se relit aussi seul au retour du réseau.
/// Quand un service fermé ailleurs reste à solder (récapitulatif illisible), « Me déconnecter » est
/// offert comme sur « Lecture impossible » : le chauffeur n'est jamais bloqué sur cet écran.
Widget _offDutyUnread(
  BuildContext context,
  WidgetRef ref,
  ServiceController controller,
  _ScaffoldBuilder scaffold,
) {
  final AppLocalizations l10n = AppLocalizations.of(context);
  final TextTheme text = FidjuTypography.of(context);
  final String? driver = ref.watch(connectedDriverProvider);
  return scaffold(
    offlineBanner: true,
    scrollHint: true,
    body: Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: <Widget>[
        Container(
          padding: const EdgeInsets.all(FidjuSpacing.lg),
          decoration: BoxDecoration(
            color: FidjuColors.gray50,
            borderRadius: BorderRadius.circular(FidjuRadii.card),
            border: Border.all(color: FidjuColors.gray200, width: 2),
          ),
          child: Row(
            children: <Widget>[
              const ExcludeSemantics(child: Icon(Icons.info_outline, size: 32)),
              const SizedBox(width: FidjuSpacing.md),
              Expanded(
                child: Semantics(
                  header: true,
                  child: Text(l10n.serviceUnreadTitle, style: text.headlineLarge),
                ),
              ),
            ],
          ),
        ),
        const SizedBox(height: FidjuSpacing.lg),
        Text(l10n.serviceLoadFailedText, style: text.bodyLarge),
        const SizedBox(height: FidjuSpacing.lg),
        // Coupure au démarrage : la dernière version du planning, ou le message de lecture
        // impossible, reste visible ici (L1-DRV-04, maquette `c_planning` hors réseau).
        // Sans « Actualiser le planning » : le bouton « Actualiser » de l'écran suffit, et
        // le planning se relit aussi seul au retour du réseau.
        const PlanningSection(showRefresh: false),
        // Le texte agrandi défile : la dernière ligne doit pouvoir finir au-dessus du
        // chevron de défilement (24 dp) posé au pied du corps.
        const SizedBox(height: FidjuSpacing.xxxl),
        const ConnectedDriverRefresh(),
      ],
    ),
    actions: <Widget>[
      if (driver != null) ConnectedDriverLine(name: driver),
      ServiceButton(label: l10n.serviceStart, onPressed: () => unawaited(_start(context, controller))),
      ServiceButton(
        label: l10n.serviceRefresh,
        kind: ServiceButtonKind.secondary,
        icon: Icons.refresh,
        onPressed: controller.reload,
      ),
      if (controller.shiftToSettleId != null)
        ServiceButton(
          label: l10n.serviceSignOut,
          kind: ServiceButtonKind.secondary,
          icon: Icons.logout,
          // Même confirmation et même logique que sur « Lecture impossible » : les actions pas encore
          // envoyées sont comptées et annoncées avant de confirmer.
          onPressed: () => unawaited(_confirmSignOut(context, ref)),
        ),
    ],
  );
}

Widget _checklist(
  BuildContext context,
  ServiceState state,
  ServiceController controller,
  _ScaffoldBuilder scaffold,
) {
  final AppLocalizations l10n = AppLocalizations.of(context);
  final TextTheme text = FidjuTypography.of(context);
  String label(ChecklistPoint point) => switch (point) {
    ChecklistPoint.tiresAndBrakes => l10n.serviceCheckTiresAndBrakes,
    ChecklistPoint.lightsAndHorn => l10n.serviceCheckLightsAndHorn,
    ChecklistPoint.cleanCabin => l10n.serviceCheckCleanCabin,
    ChecklistPoint.phoneMountedAndPowered => l10n.serviceCheckPhoneMounted,
  };
  return scaffold(
    offlineBanner: state.contextUnavailable,
    body: Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: <Widget>[
        Semantics(header: true, child: Text(l10n.serviceChecklistTitle, style: text.headlineLarge)),
        const SizedBox(height: FidjuSpacing.xs),
        Text(l10n.serviceChecklistHint, style: text.bodyLarge!.copyWith(color: FidjuColors.gray600)),
        const SizedBox(height: FidjuSpacing.lg),
        for (final ChecklistPoint point in ChecklistPoint.values) ...<Widget>[
          _ChecklistTile(
            key: ValueKey<ChecklistPoint>(point),
            label: label(point),
            checked: state.checked.contains(point),
            onTap: () => controller.togglePoint(point),
          ),
          const SizedBox(height: FidjuSpacing.smPlus),
        ],
      ],
    ),
    actions: <Widget>[
      // La raison est écrite au-dessus du bouton, qui reste inactif tant que le
      // chauffeur n'a pas touché chaque point (ADR 0060, point 1).
      ReasonLine(
        done: state.allChecked,
        text: state.allChecked
            ? l10n.serviceChecklistComplete
            : l10n.serviceChecklistReason(state.checked.length),
      ),
      ServiceButton(
        label: l10n.serviceChecklistOk,
        onPressed: state.allChecked ? controller.confirmChecklist : null,
      ),
      ServiceButton(
        label: l10n.serviceReportProblem,
        kind: ServiceButtonKind.secondary,
        icon: Icons.report_problem_outlined,
        onPressed: () => _showReportUnavailable(context),
      ),
    ],
  );
}

/// Nombre d'actions gardées sur le téléphone et pas encore envoyées (file locale) ; lève si
/// la file est illisible. Remplaçable en test.
final Provider<Future<int> Function()> pendingActionCountProvider = Provider<Future<int> Function()>(
  (Ref ref) => () => ref.read(outboxRepositoryProvider).pendingCount(),
);

/// « Me déconnecter » sur l'écran de lecture impossible : le chauffeur est prévenu
/// que son service éventuellement ouvert le reste, puis la session prend fin.
/// Si elle échoue, une fenêtre le dit.
Future<void> _confirmSignOut(BuildContext context, WidgetRef ref, {bool notMe = false}) async {
  // Les actions pas encore envoyées sont perdues à la déconnexion (ADR 0014, point 7) :
  // le chauffeur en est prévenu avant de confirmer. `null` : nombre illisible.
  final Future<int> Function() countPending = ref.read(pendingActionCountProvider);
  int? pending;
  try {
    pending = await countPending();
  } on Object {
    pending = null;
  }
  if (!context.mounted) return;
  // « Ce n'est pas moi » rappelle de qui est la session (issue #837).
  final String? driver = notMe ? ref.read(connectedDriverProvider) : null;
  final bool? confirmed = await _showSignOutConfirmation(context, pending, notMe: notMe, driver: driver);
  if (confirmed != true || !context.mounted) return;
  // Lu avant l'attente : la fin de session invalide d'autres états.
  final Future<void> Function() signOut = ref.read(driverSignOutProvider);
  try {
    await signOut();
  } on Object {
    if (!context.mounted) return;
    await _showSignOutFailed(context);
  }
}

Future<bool?> _showSignOutConfirmation(BuildContext context, int? pending, {bool notMe = false, String? driver}) {
  final AppLocalizations l10n = AppLocalizations.of(context);
  final TextTheme text = FidjuTypography.of(context);
  return showDialog<bool>(
    context: context,
    builder: (BuildContext dialogContext) => Dialog(
      backgroundColor: FidjuColors.white,
      shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(FidjuRadii.dialog)),
      child: SingleChildScrollView(
        padding: const EdgeInsets.all(FidjuSpacing.xl),
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: <Widget>[
            Semantics(header: true, child: Text(notMe ? l10n.servicePlanningNotMeTitle : l10n.serviceSignOutConfirmTitle, style: text.titleLarge)),
            const SizedBox(height: FidjuSpacing.md),
            if (driver != null) ...<Widget>[
              ConnectedDriverLine(name: driver),
              const SizedBox(height: FidjuSpacing.md),
            ],
            Text(notMe ? l10n.servicePlanningNotMeText : l10n.serviceSignOutConfirmText, style: text.bodyLarge),
            if (pending == null || pending > 0) ...<Widget>[
              const SizedBox(height: FidjuSpacing.md),
              ReasonLine(
                text: pending == null
                    ? l10n.serviceSignOutPendingUnknown
                    : l10n.serviceSignOutPending(pending),
              ),
            ],
            const SizedBox(height: FidjuSpacing.xl),
            // « Annuler » est le geste principal : c'est le moins risqué.
            ServiceButton(
              label: l10n.serviceSignOutCancel,
              onPressed: () => Navigator.of(dialogContext).pop(false),
            ),
            const SizedBox(height: FidjuSpacing.sm),
            ServiceButton(
              label: l10n.serviceSignOut,
              kind: ServiceButtonKind.secondary,
              icon: Icons.logout,
              onPressed: () => Navigator.of(dialogContext).pop(true),
            ),
          ],
        ),
      ),
    ),
  );
}

Future<void> _showSignOutFailed(BuildContext context) {
  final AppLocalizations l10n = AppLocalizations.of(context);
  final TextTheme text = FidjuTypography.of(context);
  return showDialog<void>(
    context: context,
    builder: (BuildContext dialogContext) => Dialog(
      backgroundColor: FidjuColors.white,
      shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(FidjuRadii.dialog)),
      child: SingleChildScrollView(
        padding: const EdgeInsets.all(FidjuSpacing.xl),
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: <Widget>[
            Semantics(header: true, child: Text(l10n.serviceSignOutFailedTitle, style: text.titleLarge)),
            const SizedBox(height: FidjuSpacing.md),
            Text(l10n.serviceSignOutFailed, style: text.bodyLarge),
            const SizedBox(height: FidjuSpacing.xl),
            ServiceButton(
              label: l10n.serviceClose,
              kind: ServiceButtonKind.secondary,
              onPressed: () => Navigator.of(dialogContext).pop(),
            ),
          ],
        ),
      ),
    ),
  );
}

/// « Signaler un problème » : le contrat d'API n'a aucune route pour signaler un
/// problème de véhicule avant le service. La fenêtre le dit, sans promettre
/// qu'un signalement est parti.
Future<void> _showReportUnavailable(BuildContext context) {
  final AppLocalizations l10n = AppLocalizations.of(context);
  final TextTheme text = FidjuTypography.of(context);
  return showDialog<void>(
    context: context,
    builder: (BuildContext dialogContext) => Dialog(
      backgroundColor: FidjuColors.white,
      shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(FidjuRadii.dialog)),
      child: Padding(
        padding: const EdgeInsets.all(FidjuSpacing.xl),
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: <Widget>[
            Semantics(header: true, child: Text(l10n.serviceReportUnavailableTitle, style: text.titleLarge)),
            const SizedBox(height: FidjuSpacing.md),
            Text(l10n.serviceReportUnavailableText, style: text.bodyLarge),
            const SizedBox(height: FidjuSpacing.xl),
            ServiceButton(
              label: l10n.serviceClose,
              kind: ServiceButtonKind.secondary,
              onPressed: () => Navigator.of(dialogContext).pop(),
            ),
          ],
        ),
      ),
    ),
  );
}

Widget _odometer(
  BuildContext context,
  ServiceState state,
  ServiceController controller,
  _ScaffoldBuilder scaffold,
) {
  final AppLocalizations l10n = AppLocalizations.of(context);
  final TextTheme text = FidjuTypography.of(context);
  final int? last = state.context.tablet.lastOdometerKm;
  final bool hasError = state.failure != null;
  return scaffold(
    offlineBanner: state.contextUnavailable,
    body: Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: <Widget>[
        Semantics(header: true, child: Text(l10n.serviceOdometerTitle, style: text.headlineLarge)),
        const SizedBox(height: FidjuSpacing.xs),
        Text(
          last == null ? l10n.serviceOdometerLastUnknown : l10n.serviceOdometerLast(formatKmWithUnit(last)),
          style: text.bodyLarge!.copyWith(color: FidjuColors.gray600),
        ),
        const SizedBox(height: FidjuSpacing.md),
        OdometerDisplay(km: state.odometerKm, hasError: hasError),
        if (hasError) ...<Widget>[
          const SizedBox(height: FidjuSpacing.md),
          StatusBanner(message: failureText(l10n, state), variant: StatusBannerVariant.error),
        ],
        const SizedBox(height: FidjuSpacing.lg),
        OdometerKeypad(onDigit: controller.typeDigit, onErase: controller.eraseDigit),
      ],
    ),
    actions: <Widget>[
      ServiceButton(label: l10n.serviceOdometerValidate, onPressed: controller.validateOdometer),
    ],
  );
}

Widget _warning(
  BuildContext context,
  ServiceState state,
  ServiceController controller,
  _ScaffoldBuilder scaffold,
) {
  final AppLocalizations l10n = AppLocalizations.of(context);
  final TextTheme text = FidjuTypography.of(context);
  final int last = state.context.tablet.lastOdometerKm ?? 0;
  final int entered = state.odometerKm ?? 0;
  Widget line(String label, String value, {bool highlight = false}) => Container(
    margin: const EdgeInsets.only(bottom: FidjuSpacing.sm),
    padding: const EdgeInsets.symmetric(horizontal: FidjuSpacing.lg, vertical: FidjuSpacing.md),
    decoration: BoxDecoration(
      color: highlight ? FidjuColors.yellowLight : FidjuColors.gray50,
      borderRadius: BorderRadius.circular(FidjuRadii.card),
      border: Border.all(color: highlight ? FidjuColors.yellow : FidjuColors.gray200, width: 2),
    ),
    child: Row(
      children: <Widget>[
        Expanded(
          child: Text(
            label,
            style: text.labelMedium!.copyWith(color: highlight ? FidjuColors.black : FidjuColors.gray600),
          ),
        ),
        const SizedBox(width: FidjuSpacing.sm),
        Text(value, style: text.titleLarge!.copyWith(fontWeight: FontWeight.w800)),
      ],
    ),
  );
  return scaffold(
    offlineBanner: state.contextUnavailable,
    body: Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: <Widget>[
        const ServiceRoundIcon(icon: Icons.info_outline),
        const SizedBox(height: FidjuSpacing.md),
        Semantics(
          header: true,
          child: Text(l10n.serviceWarningTitle, textAlign: TextAlign.center, style: text.headlineLarge),
        ),
        const SizedBox(height: FidjuSpacing.lg),
        line(l10n.serviceWarningLast, formatKmWithUnit(last)),
        line(l10n.serviceWarningEntered, formatKmWithUnit(entered)),
        line(l10n.serviceWarningGap, l10n.serviceWarningGapKm(formatKmWithUnit(entered - last)), highlight: true),
        const SizedBox(height: FidjuSpacing.sm),
        Text(l10n.serviceWarningText, style: text.bodyLarge),
      ],
    ),
    // « Corriger » est le geste principal : une faute de frappe est le cas le plus
    // probable ; confirmer reste un geste volontaire (maquette, ADR 0060).
    actions: <Widget>[
      ServiceButton(label: l10n.serviceWarningFix, onPressed: controller.correctOdometer),
      ServiceButton(
        label: l10n.serviceWarningConfirm,
        kind: ServiceButtonKind.secondary,
        onPressed: controller.confirmHighOdometer,
      ),
    ],
  );
}

/// « Prendre mon service » : tant qu'un service fermé ailleurs est à solder, l'ouverture ne démarre pas ;
/// une action en attente d'envoi ouvre l'écran « En attente d'envoi ».
Future<void> _start(BuildContext context, ServiceController controller) async {
  final StartOutcome outcome = await controller.requestStart();
  if (outcome == StartOutcome.showQueue && context.mounted) await openQueueScreen(context);
}

Widget _available(
  BuildContext context,
  ServiceState state,
  String vehicleTitle,
  _ScaffoldBuilder scaffold,
  VoidCallback onClose,
  VoidCallback onHailed,
  String? notice,
  Widget? loadFailure,
  LostReport? lostReport, {
  required bool offline,
}) {
  final AppLocalizations l10n = AppLocalizations.of(context);
  final TextTheme text = FidjuTypography.of(context);
  final Shift? shift = state.shift;
  // Un message à la fois : l'avis attend la fin du message de 8 secondes de « Disponible ».
  final LostReport? shownReport = notice == null ? lostReport : null;
  // Tant que l'avis est là, l'écran se resserre pour que tout tienne sans défiler : ligne du
  // service repliée, état sur deux lignes, compteurs repliés à texte agrandi.
  final bool compact = shownReport != null && shownReport.kind != LostReportKind.saved;
  final bool largeText = MediaQuery.textScalerOf(context).scale(14) / 14 >= 1.15;
  return scaffold(
    dark: true,
    // Sans réseau : bandeau à la place de la carte, comme sur les écrans de course.
    offlineBanner: offline,
    // Texte agrandi : la zone centrale défile (message de fin, échec de lecture, bloc vert)
    // et un indice dit qu'il reste du contenu sous le bord.
    scrollHint: true,
    tightBody: compact,
    // Action secondaire : la fermeture est un geste volontaire, jamais le plus proche
    // du pouce (maquette « Disponible »).
    actions: <Widget>[
      // Geste clé : une course hélée démarre en un seul toucher (96 dp, ADR 0058).
      ServiceButton(
        label: l10n.hailedButton,
        caption: l10n.hailedButtonCaption,
        leading: const TricycleIcon(size: 36),
        keyGesture: true,
        onPressed: onHailed,
      ),
      ServiceButton(
        label: l10n.serviceCloseShift,
        kind: ServiceButtonKind.secondary,
        icon: Icons.logout,
        onPressed: onClose,
      ),
    ],
    body: Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: <Widget>[
        if (shift != null && !compact)
          Padding(
            padding: const EdgeInsets.only(bottom: FidjuSpacing.md),
            child: Text(
              l10n.serviceAvailableSince(vehicleTitle, DakarTime.formatTime(shift.startedAt)),
              style: text.bodyLarge!.copyWith(color: FidjuColors.gray200),
            ),
          ),
        // Fin de proposition : message seul, sans bouton (maquette c_offre_refusee).
        if (notice != null)
          Padding(
            padding: const EdgeInsets.only(bottom: FidjuSpacing.md),
            child: OfferOutcomeNotice(
              text: notice,
              // Signalement enregistré : coche, comme les autres enregistrements réussis.
              icon: notice == l10n.reportDone ? Icons.check_circle_outline : Icons.info_outline,
            ),
          ),
        // Après l'annulation de la course : porte d'entrée « Signaler le passager », sous le
        // message, au-dessus de « Course hélée » (L1-SAF-02). Absente dans tout autre cas.
        if (notice != null) const ReportCancelledEntry(),
        // Lecture de la proposition en échec : message court et « Actualiser ».
        if (loadFailure != null)
          Padding(
            padding: const EdgeInsets.only(bottom: FidjuSpacing.md),
            child: loadFailure,
          ),
        // Signalement non envoyé, non confirmé ou refusé : reste jusqu'à un de ses boutons.
        if (shownReport != null) LostReportCard(lost: shownReport),
        // Encaissement en espèces encore en file : rappel au-dessus de l'état, sans rien
        // désactiver (L1-PAY-01, proposition 52).
        const CashQueuedReminderCard(),
        // Déclaration Wave gardée puis refusée (réglage inactif, ADR 0089) : avis jusqu'à sa fermeture.
        const WaveQrRefusedNoticeCard(),
        Semantics(
          liveRegion: true,
          container: true,
          child: Container(
            padding: compact
                ? const EdgeInsets.symmetric(horizontal: FidjuSpacing.lg, vertical: FidjuSpacing.sm)
                : const EdgeInsets.all(FidjuSpacing.xl),
            decoration: BoxDecoration(
              // Sans réseau : gris foncé `--noir-3` de la charte.
              color: offline ? _availableOfflineColor : FidjuColors.green,
              borderRadius: BorderRadius.circular(FidjuRadii.card),
            ),
            child: Row(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: <Widget>[
                ExcludeSemantics(
                  child: offline
                      ? const Icon(Icons.wifi_off_outlined, size: 40, color: FidjuColors.yellow)
                      : const Icon(Icons.radio_button_checked, size: 40, color: FidjuColors.white),
                ),
                const SizedBox(width: FidjuSpacing.lg),
                Expanded(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: <Widget>[
                      // Le titre se réduit plutôt que de se couper (texte agrandi).
                      FittedBox(
                        fit: BoxFit.scaleDown,
                        alignment: AlignmentDirectional.centerStart,
                        child: Text(
                          l10n.serviceAvailableTitle,
                          maxLines: 1,
                          style: text.displayLarge!.copyWith(
                            color: FidjuColors.white,
                            fontSize: compact ? 28 : (offline ? 30 : 40),
                          ),
                        ),
                      ),
                      // La conséquence de la coupure reste écrite, même avec l'avis : le corps
                      // défile si la place manque.
                      if (offline)
                        Text(
                          l10n.serviceAvailableOffline,
                          style: text.bodyLarge!.copyWith(color: FidjuColors.white),
                        ),
                      // Avis affiché et texte agrandi : l'icône et « Disponible » seuls, pour
                      // que rien ne passe sous le bord.
                      if (!offline && !(compact && largeText))
                        Text(
                          l10n.serviceAvailableWaiting,
                          style: (compact ? text.bodyLarge! : text.titleLarge!).copyWith(
                            color: FidjuColors.white,
                          ),
                        ),
                      if (!offline && !compact)
                        Text(
                          l10n.serviceAvailableHint,
                          style: text.bodyLarge!.copyWith(color: FidjuColors.white),
                        ),
                    ],
                  ),
                ),
              ],
            ),
          ),
        ),
        // Compteurs du jour lus au cœur, entre l'état et « Course hélée » (charte).
        // Relus à chaque retour sur « Disponible » : l'écran est reconstruit.
        if (!(compact && largeText)) ...<Widget>[
          const SizedBox(height: FidjuSpacing.sm),
          DayCountersView(shiftId: shift?.id),
        ],
      ],
    ),
  );
}

/// Fond du bloc d'état de « Disponible » sans réseau (charte : `#3A3A3A`).
const Color _availableOfflineColor = Color(0xFF3A3A3A);

class _ChecklistTile extends StatelessWidget {
  const _ChecklistTile({
    super.key,
    required this.label,
    required this.checked,
    required this.onTap,
  });

  final String label;
  final bool checked;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final TextTheme text = FidjuTypography.of(context);
    return Semantics(
      checked: checked,
      label: checked ? l10n.serviceCheckLabelVerified(label) : l10n.serviceCheckLabelNotVerified(label),
      excludeSemantics: true,
      onTap: onTap,
      child: Material(
        color: checked ? FidjuColors.greenLight : FidjuColors.gray50,
        shape: RoundedRectangleBorder(
          borderRadius: BorderRadius.circular(FidjuRadii.card),
          side: BorderSide(color: checked ? FidjuColors.green : FidjuColors.gray200, width: 2),
        ),
        child: InkWell(
          customBorder: RoundedRectangleBorder(borderRadius: BorderRadius.circular(FidjuRadii.card)),
          onTap: onTap,
          child: ConstrainedBox(
            constraints: BoxConstraints(minHeight: FidjuMetrics.touchTarget(context)),
            child: Padding(
              padding: const EdgeInsets.symmetric(horizontal: FidjuSpacing.lg, vertical: FidjuSpacing.md),
              child: Row(
                children: <Widget>[
                  Container(
                    width: 32,
                    height: 32,
                    decoration: BoxDecoration(
                      color: checked ? FidjuColors.green : FidjuColors.white,
                      borderRadius: BorderRadius.circular(FidjuSpacing.sm),
                      border: Border.all(color: checked ? FidjuColors.green : FidjuColors.gray600, width: 3),
                    ),
                    child: checked ? const Icon(Icons.check, size: 22, color: FidjuColors.white) : null,
                  ),
                  const SizedBox(width: FidjuSpacing.lg),
                  Expanded(child: Text(label, style: text.titleLarge)),
                ],
              ),
            ),
          ),
        ),
      ),
    );
  }
}

/// Prévient le parcours de fermeture qu'un service ouvert est affiché : une
/// fermeture mise en file avant un redémarrage est alors retrouvée.
class _AttachClose extends ConsumerStatefulWidget {
  const _AttachClose({required this.shift, required this.child});

  final Shift? shift;
  final Widget child;

  @override
  ConsumerState<_AttachClose> createState() => _AttachCloseState();
}

class _AttachCloseState extends ConsumerState<_AttachClose> {
  @override
  void initState() {
    super.initState();
    final Shift? shift = widget.shift;
    if (shift == null) return;
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (!mounted) return;
      unawaited(ref.read(closeControllerProvider.notifier).attach(shift));
      // Retrouve aussi une course hélée restée en file avant un redémarrage.
      unawaited(ref.read(hailedControllerProvider.notifier).attach());
    });
  }

  @override
  Widget build(BuildContext context) => widget.child;
}
