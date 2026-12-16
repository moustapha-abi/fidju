import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';

import '../../l10n/generated/app_localizations.dart';
import '../ride/tracking/ride_summary.dart';
import '../ride/tracking/ride_tracking.dart';
import '../ride/tracking/tracked_ride.dart';
import '../ride/tracking/tracking_route.dart';
import 'cancel_controller.dart';
import 'cancel_models.dart';
import 'cancel_state.dart';

/// Part maximale de la hauteur de l'écran réservée à la ligne d'état et aux boutons : au-delà
/// (texte très agrandi), ils défilent à leur tour au lieu de déborder.
const double _footerMaxShare = 0.55;

/// Libellé français d'une raison : c'est aussi le motif envoyé au cœur.
String cancelReasonLabel(AppLocalizations l10n, CancelReason reason) => switch (reason) {
  CancelReason.changedMind => l10n.cancelReasonChangedMind,
  CancelReason.waitTooLong => l10n.cancelReasonWaitTooLong,
  CancelReason.wrongRoute => l10n.cancelReasonWrongRoute,
  CancelReason.otherTransport => l10n.cancelReasonOtherTransport,
  CancelReason.other => l10n.cancelReasonOther,
};

/// Texte d'une annulation non confirmée selon sa cause ; sans réseau, le texte qui dit
/// d'attendre le retour du réseau.
String cancelUncertainText(AppLocalizations l10n, CancelDoubtCause cause, {required bool offline}) {
  if (offline) return l10n.cancelUncertainOffline;
  return switch (cause) {
    CancelDoubtCause.network => l10n.cancelUncertainNetwork,
    CancelDoubtCause.serverBusy => l10n.cancelUncertainServerBusy,
    CancelDoubtCause.inProgress => l10n.cancelUncertainInProgress,
  };
}

/// Texte d'un refus (401, 403, 404, 400). Reçu au renvoi, il ne dit jamais « votre demande
/// n'a rien annulé » : le premier envoi a pu aboutir.
String cancelRefusalText(AppLocalizations l10n, CancelRefusal refusal, {required bool resent}) =>
    switch (refusal) {
      CancelRefusal.sessionRequired =>
        resent ? l10n.cancelResentSession : l10n.cancelRefusedSession,
      CancelRefusal.forbidden =>
        resent ? l10n.cancelResentForbidden : l10n.cancelRefusedForbidden,
      CancelRefusal.notFound => resent ? l10n.cancelResentNotFound : l10n.cancelRefusedNotFound,
      CancelRefusal.refused => resent ? l10n.cancelResentOther : l10n.cancelRefusedOther,
    };

/// Écran plein d'annulation (maquette `p_annuler`, proposition 59 du design) : titre, rappel
/// de la course, cinq raisons à toucher, puis, fixés en bas, une ligne d'état,
/// « Confirmer l'annulation » et « Retour au suivi ». Ne fait aucun appel réseau : tout
/// passe par [CancelController].
class CancelScreen extends ConsumerStatefulWidget {
  const CancelScreen({super.key});

  @override
  ConsumerState<CancelScreen> createState() => _CancelScreenState();
}

class _CancelScreenState extends ConsumerState<CancelScreen> {
  late final CancelController _controller;

  /// Jeton de l'ouverture que cet écran montre : sa fermeture ne quitte que celle-là.
  late final int _token;

  /// L'écran se ferme une seule fois : deux fermetures dépileraient aussi le suivi.
  bool _closing = false;

  /// Un chauffeur est attribué (`ACCEPTEE`, `SUR_PLACE`) : « Annuler la course ? ». Gardé
  /// quand la course n'est plus lisible (session terminée).
  bool _assigned = false;

  @override
  void initState() {
    super.initState();
    _controller = ref.read(cancelControllerProvider.notifier);
    _token = _controller.token;
  }

  @override
  void dispose() {
    // Quelle que soit la façon dont l'écran se ferme, le parcours est quitté (sans effet
    // s'il l'est déjà).
    unawaited(_controller.leave(_token));
    super.dispose();
  }

  void _close() {
    if (_closing || !mounted) return;
    _closing = true;
    final GoRouter? router = GoRouter.maybeOf(context);
    if (router == null) return;
    if (router.canPop()) {
      router.pop();
    } else {
      router.go(trackingRoutePath);
    }
  }

  /// « Retour au suivi » : la course est relue quand une annulation reste incertaine ou
  /// refusée ; rien n'est annulé.
  void _back() {
    if (!ref.read(cancelControllerProvider).canGoBack) return;
    unawaited(_controller.leave(_token));
    _close();
  }

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final TextTheme text = FidjuTypography.of(context);
    final CancelState state = ref.watch(cancelControllerProvider);
    final TrackedRide? ride = ref.watch(rideTrackingProvider.select((TrackingState s) => s.ride));
    if (ride != null) {
      // Un chauffeur est attribué dès `ACCEPTEE`, y compris si la course passe `EN_COURSE`
      // écran ouvert ; il ne l'est plus quand la course retourne en recherche.
      switch (ride.stage) {
        case TrackingStage.accepted:
        case TrackingStage.arrived:
        case TrackingStage.inProgress:
          _assigned = true;
        case TrackingStage.searching:
        case TrackingStage.operatorDispatch:
          _assigned = false;
        default:
          break;
      }
    }

    ref.listen<CancelState>(cancelControllerProvider, (CancelState? previous, CancelState next) {
      // 200 : la course est annulée, le suivi dit « Course annulée ». Fin de session ou
      // autre compte : l'état est vidé, l'écran se ferme.
      final bool done = next.phase == CancelPhase.done && previous?.phase != CancelPhase.done;
      final bool purged = next.rideId == null && previous?.rideId != null;
      if (done || purged) _close();
    });
    // La course est finie (annulée par un autre, terminée, payée) : il n'y a plus rien à
    // annuler, le suivi dit où elle en est.
    ref.listen<bool>(
      rideTrackingProvider.select((TrackingState s) {
        final TrackedRide? current = s.ride;
        return current != null && cancelRideEnded(current);
      }),
      (bool? previous, bool closed) {
        if (closed) _close();
      },
    );

    if (state.rideId == null) {
      WidgetsBinding.instance.addPostFrameCallback((Duration _) => _close());
      return const Scaffold(backgroundColor: FidjuColors.white);
    }

    final bool refusal =
        state.phase == CancelPhase.notCancellable || state.phase == CancelPhase.refused;
    // Pendant l'envoi, le geste « retour » du système ne ferme pas l'écran : le passager
    // ne le quitte pas sans savoir.
    return PopScope(
      canPop: state.canGoBack,
      onPopInvokedWithResult: (bool didPop, Object? result) {
        if (didPop) unawaited(_controller.leave(_token));
      },
      child: Scaffold(
        backgroundColor: FidjuColors.white,
        body: SafeArea(
          child: Semantics(
            scopesRoute: true,
            explicitChildNodes: true,
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: <Widget>[
                if (state.offline)
                  Padding(
                    padding: const EdgeInsets.fromLTRB(
                      FidjuSpacing.lg,
                      FidjuSpacing.lg,
                      FidjuSpacing.lg,
                      0,
                    ),
                    child: OfflineBanner(
                      key: const ValueKey<String>('cancel-offline'),
                      message: l10n.cancelOfflineBanner,
                    ),
                  ),
                Expanded(
                  child: refusal
                      ? _RefusalView(state: state, text: text, onBack: _back)
                      : _ChoiceView(
                          state: state,
                          ride: ride,
                          assigned: _assigned,
                          text: text,
                          onChoose: (CancelReason reason) =>
                              _controller.choose(reason, cancelReasonLabel(l10n, reason)),
                          onConfirm: () => unawaited(_controller.confirm()),
                          onBack: _back,
                        ),
                ),
              ],
            ),
          ),
        ),
      ),
    );
  }
}

/// Confirmation : titre, rappel, question, raisons (zone qui défile) ; ligne d'état et
/// boutons (fixes).
class _ChoiceView extends StatelessWidget {
  const _ChoiceView({
    required this.state,
    required this.ride,
    required this.assigned,
    required this.text,
    required this.onChoose,
    required this.onConfirm,
    required this.onBack,
  });

  final CancelState state;
  final TrackedRide? ride;
  final bool assigned;
  final TextTheme text;
  final ValueChanged<CancelReason> onChoose;
  final VoidCallback onConfirm;
  final VoidCallback onBack;

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final String title = state.uncertain
        ? l10n.cancelUncertainTitle
        : (assigned ? l10n.cancelTitleRide : l10n.cancelTitleRequest);
    final bool sending = state.phase == CancelPhase.sending;

    final ({IconData? icon, bool busy, String message}) status;
    if (sending) {
      status = (icon: null, busy: true, message: l10n.cancelSending);
    } else if (state.offline) {
      status = (
        icon: Icons.wifi_off_outlined,
        busy: false,
        message: state.uncertain
            ? cancelUncertainText(l10n, state.doubt!, offline: true)
            : l10n.cancelOfflineReason,
      );
    } else if (state.uncertain) {
      status = (
        icon: Icons.error_outline,
        busy: false,
        message: cancelUncertainText(l10n, state.doubt!, offline: false),
      );
    } else if (state.reason != null) {
      status = (
        icon: Icons.check_circle_outline,
        busy: false,
        message: assigned ? l10n.cancelHintRide : l10n.cancelHintRequest,
      );
    } else {
      status = (icon: Icons.info_outline, busy: false, message: l10n.cancelHintChoose);
    }

    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: <Widget>[
        Expanded(
          child: _HintedScroll(
            padding: const EdgeInsets.fromLTRB(
              FidjuSpacing.lg,
              FidjuSpacing.lg,
              FidjuSpacing.lg,
              FidjuSpacing.xxl,
            ),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: <Widget>[
                Semantics(
                  header: true,
                  child: Text(
                    title,
                    key: const ValueKey<String>('cancel-title'),
                    style: text.headlineLarge,
                  ),
                ),
                if (ride != null) ...<Widget>[
                  const SizedBox(height: FidjuSpacing.md),
                  RideSummary(
                    ride: ride!,
                    text: text,
                    boxKey: const ValueKey<String>('cancel-summary'),
                  ),
                ],
                const SizedBox(height: FidjuSpacing.lg),
                Semantics(
                  header: true,
                  child: Text(
                    l10n.cancelQuestion,
                    key: const ValueKey<String>('cancel-question'),
                    style: text.titleLarge,
                  ),
                ),
                const SizedBox(height: FidjuSpacing.sm),
                Semantics(
                  container: true,
                  label: l10n.cancelQuestion,
                  child: Column(
                    key: const ValueKey<String>('cancel-reasons'),
                    crossAxisAlignment: CrossAxisAlignment.stretch,
                    children: <Widget>[
                      for (final CancelReason reason in CancelReason.values) ...<Widget>[
                        _ReasonRow(
                          key: ValueKey<String>('cancel-reason-${reason.name}'),
                          label: cancelReasonLabel(l10n, reason),
                          selected: state.reason == reason,
                          locked: state.locked,
                          text: text,
                          onTap: () => onChoose(reason),
                        ),
                        if (reason != CancelReason.values.last)
                          const SizedBox(height: FidjuSpacing.sm),
                      ],
                    ],
                  ),
                ),
              ],
            ),
          ),
        ),
        ConstrainedBox(
          constraints: BoxConstraints(maxHeight: MediaQuery.sizeOf(context).height * _footerMaxShare),
          child: SingleChildScrollView(
            padding: const EdgeInsets.fromLTRB(
              FidjuSpacing.lg,
              0,
              FidjuSpacing.lg,
              FidjuSpacing.lg,
            ),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: <Widget>[
                _StatusLine(
                  key: const ValueKey<String>('cancel-status'),
                  icon: status.icon,
                  busy: status.busy,
                  message: status.message,
                  text: text,
                ),
                const SizedBox(height: FidjuSpacing.sm),
                _ActionButton(
                  key: const ValueKey<String>('cancel-confirm'),
                  label: state.uncertain ? l10n.cancelRetry : l10n.cancelConfirm,
                  primary: true,
                  onPressed: state.canConfirm ? onConfirm : null,
                ),
                const SizedBox(height: FidjuSpacing.sm),
                _ActionButton(
                  key: const ValueKey<String>('cancel-back'),
                  label: l10n.cancelBack,
                  primary: false,
                  onPressed: state.canGoBack ? onBack : null,
                ),
              ],
            ),
          ),
        ),
      ],
    );
  }
}

/// Refus du cœur, gabarit « formulaire » : pastille jaune, titre, texte, « Retour au suivi »
/// (jaune, jamais rouge), qui relit la course.
class _RefusalView extends StatelessWidget {
  const _RefusalView({required this.state, required this.text, required this.onBack});

  final CancelState state;
  final TextTheme text;
  final VoidCallback onBack;

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final bool notCancellable = state.phase == CancelPhase.notCancellable;
    final String title = notCancellable
        ? l10n.cancelNotCancellableTitle
        : (state.resent ? l10n.cancelUncertainTitle : l10n.cancelRefusedTitle);
    final List<String> paragraphs = notCancellable
        ? <String>[
            l10n.cancelNotCancellableText,
            state.resent ? l10n.cancelNotCancellableNextResent : l10n.cancelNotCancellableNext,
          ]
        : <String>[
            cancelRefusalText(l10n, state.refusal ?? CancelRefusal.refused, resent: state.resent),
          ];
    return Center(
      child: SingleChildScrollView(
        key: const ValueKey<String>('cancel-refusal'),
        padding: const EdgeInsets.all(FidjuSpacing.xl),
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: <Widget>[
            Center(
              child: ExcludeSemantics(
                child: Container(
                  width: 80,
                  height: 80,
                  decoration: const BoxDecoration(color: FidjuColors.yellow, shape: BoxShape.circle),
                  child: Icon(
                    notCancellable ? Icons.info_outline : Icons.error_outline,
                    color: FidjuColors.black,
                    size: 40,
                  ),
                ),
              ),
            ),
            const SizedBox(height: FidjuSpacing.lg),
            Semantics(
              liveRegion: true,
              container: true,
              child: Column(
                children: <Widget>[
                  Semantics(
                    header: true,
                    child: Text(
                      title,
                      key: const ValueKey<String>('cancel-refusal-title'),
                      textAlign: TextAlign.center,
                      style: text.headlineLarge,
                    ),
                  ),
                  for (final String paragraph in paragraphs) ...<Widget>[
                    const SizedBox(height: FidjuSpacing.md),
                    Text(paragraph, textAlign: TextAlign.center, style: text.bodyLarge),
                  ],
                ],
              ),
            ),
            const SizedBox(height: FidjuSpacing.xxl),
            _ActionButton(
              key: const ValueKey<String>('cancel-back'),
              label: l10n.cancelBack,
              primary: true,
              onPressed: onBack,
            ),
          ],
        ),
      ),
    );
  }
}

/// Une raison : rond à cocher et libellé, 56 dp au moins. La ligne choisie a un contour noir
/// épais, un fond jaune pâle et un point noir : la sélection ne repose pas sur la couleur
/// seule. Verrouillée, elle ne répond plus au toucher.
class _ReasonRow extends StatelessWidget {
  const _ReasonRow({
    super.key,
    required this.label,
    required this.selected,
    required this.locked,
    required this.text,
    required this.onTap,
  });

  final String label;
  final bool selected;
  final bool locked;
  final TextTheme text;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) {
    final TextStyle style = (selected ? text.labelLarge! : text.bodyLarge!).copyWith(
      color: locked && !selected ? FidjuColors.gray600 : FidjuColors.black,
      fontWeight: selected ? FontWeight.w700 : FontWeight.w600,
    );
    return Semantics(
      container: true,
      inMutuallyExclusiveGroup: true,
      checked: selected,
      enabled: !locked,
      label: label,
      excludeSemantics: true,
      onTap: locked ? null : onTap,
      child: Material(
        color: selected ? FidjuColors.yellowLight : FidjuColors.white,
        shape: RoundedRectangleBorder(
          borderRadius: BorderRadius.circular(FidjuRadii.field),
          side: BorderSide(
            color: selected ? FidjuColors.black : FidjuColors.gray600,
            width: selected ? 3 : 1.5,
          ),
        ),
        child: InkWell(
          customBorder: RoundedRectangleBorder(
            borderRadius: BorderRadius.circular(FidjuRadii.field),
          ),
          onTap: locked ? null : onTap,
          child: ConstrainedBox(
            constraints: const BoxConstraints(minHeight: 56),
            child: Padding(
              padding: const EdgeInsets.symmetric(
                horizontal: FidjuSpacing.mdPlus,
                vertical: FidjuSpacing.sm,
              ),
              child: Row(
                children: <Widget>[
                  Container(
                    width: 24,
                    height: 24,
                    alignment: Alignment.center,
                    decoration: BoxDecoration(
                      shape: BoxShape.circle,
                      border: Border.all(
                        color: selected ? FidjuColors.black : FidjuColors.gray600,
                        width: 2,
                      ),
                    ),
                    child: selected
                        ? const DecoratedBox(
                            decoration: BoxDecoration(
                              color: FidjuColors.black,
                              shape: BoxShape.circle,
                            ),
                            child: SizedBox.square(dimension: 12),
                          )
                        : null,
                  ),
                  const SizedBox(width: FidjuSpacing.md),
                  Expanded(child: Text(label, style: style)),
                ],
              ),
            ),
          ),
        ),
      ),
    );
  }
}

/// Ligne d'état au-dessus des boutons : dit pourquoi le bouton est inactif, ou ce qui suit.
/// À la taille du corps (16,5 px, 600), comme la raison d'un bouton inactif de la charte.
class _StatusLine extends StatelessWidget {
  const _StatusLine({
    super.key,
    required this.icon,
    required this.busy,
    required this.message,
    required this.text,
  });

  final IconData? icon;

  /// Envoi en cours : un anneau jaune sur disque noir précède le texte.
  final bool busy;
  final String message;
  final TextTheme text;

  @override
  Widget build(BuildContext context) => Semantics(
    liveRegion: true,
    container: true,
    child: DecoratedBox(
      decoration: BoxDecoration(
        color: FidjuColors.gray50,
        borderRadius: BorderRadius.circular(FidjuRadii.card),
      ),
      child: Padding(
        padding: const EdgeInsets.all(FidjuSpacing.md),
        child: Row(
          children: <Widget>[
            ExcludeSemantics(
              child: busy
                  ? Container(
                      padding: const EdgeInsets.all(FidjuSpacing.xs),
                      decoration: const BoxDecoration(
                        color: FidjuColors.black,
                        shape: BoxShape.circle,
                      ),
                      child: const SizedBox.square(
                        dimension: 20,
                        child: CircularProgressIndicator(
                          color: FidjuColors.yellow,
                          backgroundColor: FidjuColors.gray600,
                          strokeWidth: 3,
                        ),
                      ),
                    )
                  : Icon(icon, size: 22),
            ),
            const SizedBox(width: FidjuSpacing.md),
            Expanded(
              child: Text(
                message,
                style: text.bodyLarge!.copyWith(fontWeight: FontWeight.w600),
              ),
            ),
          ],
        ),
      ),
    ),
  );
}

/// Bouton de 60 dp au moins : jaune (principal) ou contour noir (secondaire) ; gris quand il
/// est inactif. La raison de l'inactivité est dite par la ligne d'état, pas sous le bouton.
class _ActionButton extends StatelessWidget {
  const _ActionButton({
    super.key,
    required this.label,
    required this.primary,
    required this.onPressed,
  });

  final String label;
  final bool primary;
  final VoidCallback? onPressed;

  @override
  Widget build(BuildContext context) {
    final bool enabled = onPressed != null;
    final Color background = !enabled
        ? FidjuColors.gray200
        : (primary ? FidjuColors.yellow : FidjuColors.white);
    final Color foreground = enabled ? FidjuColors.black : FidjuColors.gray600;
    final TextStyle style = FidjuTypography.of(
      context,
    ).labelLarge!.copyWith(color: foreground, fontWeight: FontWeight.w700);
    return TextButton(
      onPressed: onPressed,
      style: ButtonStyle(
        minimumSize: WidgetStatePropertyAll<Size>(
          Size(FidjuMetrics.touchTarget(context), FidjuMetrics.buttonHeight(context)),
        ),
        padding: const WidgetStatePropertyAll<EdgeInsets>(
          EdgeInsets.symmetric(horizontal: FidjuSpacing.xl, vertical: FidjuSpacing.md),
        ),
        backgroundColor: WidgetStatePropertyAll<Color>(background),
        foregroundColor: WidgetStatePropertyAll<Color>(foreground),
        textStyle: WidgetStatePropertyAll<TextStyle>(style),
        side: WidgetStatePropertyAll<BorderSide>(
          enabled && !primary
              ? const BorderSide(color: FidjuColors.black, width: 2)
              : BorderSide.none,
        ),
        shape: WidgetStatePropertyAll<OutlinedBorder>(
          RoundedRectangleBorder(borderRadius: BorderRadius.circular(FidjuRadii.button)),
        ),
      ),
      child: Text(label, textAlign: TextAlign.center, style: style),
    );
  }
}

/// Corps défilant avec un indice « il y a la suite » au pied : dégradé de 24 dp et chevron,
/// visibles seulement tant qu'il reste du contenu sous le bord (charte, indice de
/// défilement, proposition 19). Même comportement que celui de l'app chauffeur, qui n'est
/// pas dans `mobile/shared` (déplacer ce composant est un choix hors de cette partie).
class _HintedScroll extends StatefulWidget {
  const _HintedScroll({required this.padding, required this.child});

  final EdgeInsets padding;
  final Widget child;

  @override
  State<_HintedScroll> createState() => _HintedScrollState();
}

class _HintedScrollState extends State<_HintedScroll> {
  final ScrollController _controller = ScrollController();
  bool _more = false;

  @override
  void initState() {
    super.initState();
    _controller.addListener(_update);
  }

  @override
  void dispose() {
    _controller.dispose();
    super.dispose();
  }

  void _update() {
    if (!mounted || !_controller.hasClients) return;
    final ScrollPosition position = _controller.position;
    final bool more = position.pixels < position.maxScrollExtent - 1;
    if (more != _more) setState(() => _more = more);
  }

  @override
  Widget build(BuildContext context) => Stack(
    children: <Widget>[
      NotificationListener<ScrollMetricsNotification>(
        onNotification: (ScrollMetricsNotification _) {
          // Les dimensions changent (texte agrandi, contenu qui évolue) : relire après la mise
          // en page.
          WidgetsBinding.instance.addPostFrameCallback((Duration _) => _update());
          return false;
        },
        child: SingleChildScrollView(
          key: const ValueKey<String>('cancel-scroll'),
          controller: _controller,
          padding: widget.padding,
          child: widget.child,
        ),
      ),
      if (_more)
        const Positioned(
          left: 0,
          right: 0,
          bottom: 0,
          height: 24,
          child: IgnorePointer(
            child: ExcludeSemantics(
              child: DecoratedBox(
                key: ValueKey<String>('cancel-scroll-hint'),
                decoration: BoxDecoration(
                  gradient: LinearGradient(
                    begin: Alignment.topCenter,
                    end: Alignment.bottomCenter,
                    colors: <Color>[Color(0x00FFFFFF), FidjuColors.white],
                  ),
                ),
                child: Align(
                  alignment: Alignment.bottomCenter,
                  child: Icon(Icons.keyboard_arrow_down, size: 24, color: FidjuColors.black),
                ),
              ),
            ),
          ),
        ),
    ],
  );
}
