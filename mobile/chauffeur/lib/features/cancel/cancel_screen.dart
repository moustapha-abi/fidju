import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../l10n/generated/app_localizations.dart';
import '../ride/ride_models.dart';
import '../ride/ride_screen.dart' show RideDarkCard, RideStatusPill;
import '../ride/widgets/offline_strip.dart';
import '../ride/widgets/ride_button.dart';
import '../ride/widgets/ride_scaffold.dart';
import '../service/widgets/service_button.dart';
import '../service/widgets/service_notice.dart';
import '../service/widgets/service_scaffold.dart';
import 'cancel_controller.dart';
import 'cancel_gateway.dart';
import 'cancel_state.dart';

/// Ouvre l'écran d'annulation de [ride] (`ACCEPTEE` ou `SUR_PLACE`) par-dessus la course.
///
/// Remet le parcours à une saisie vide AVANT de poser l'écran : jamais le motif d'une
/// annulation précédente. [onCancelled] est appelé quand le cœur a enregistré
/// l'annulation, après la fermeture de l'écran.
Future<void> openCancelScreen(
  BuildContext context,
  DriverRide ride, {
  VoidCallback? onCancelled,
}) {
  ProviderScope.containerOf(context, listen: false)
      .read(cancelControllerProvider.notifier)
      .open(ride);
  return Navigator.of(context).push(
    MaterialPageRoute<void>(
      builder: (BuildContext routeContext) => CancelScreen(onCancelled: onCancelled),
    ),
  );
}

/// Annulation de la course par le chauffeur : motif obligatoire, « Confirmer l'annulation »,
/// ou « Annulation impossible » (L1-RID-04, maquette : point 19 du README du design).
///
/// Ne fait aucun appel réseau : tout passe par [CancelController]. « Revenir à la course »
/// ferme l'écran sans rien annuler.
class CancelScreen extends ConsumerStatefulWidget {
  const CancelScreen({super.key, this.onCancelled});

  /// Appelé après la fermeture de l'écran, quand l'annulation est enregistrée.
  final VoidCallback? onCancelled;

  @override
  ConsumerState<CancelScreen> createState() => _CancelScreenState();
}

class _CancelScreenState extends ConsumerState<CancelScreen> {
  /// Gardé pour [dispose] : `ref` n'y est plus utilisable.
  late final CancelController _controller;

  /// Parcours auquel appartient cet écran : un autre écran ouvert depuis ne doit pas être vidé.
  late final int _session;

  final TextEditingController _text = TextEditingController();

  @override
  void initState() {
    super.initState();
    _controller = ref.read(cancelControllerProvider.notifier);
    _session = _controller.session;
    _text.text = ref.read(cancelControllerProvider).reason;
  }

  @override
  void dispose() {
    _text.dispose();
    // Écran fermé : motif, clé et abonnements sont libérés. Hors de la destruction de
    // l'arbre : un provider ne se modifie pas pendant qu'il se défait.
    final CancelController controller = _controller;
    final int session = _session;
    scheduleMicrotask(() => controller.close(session: session));
    super.dispose();
  }

  void _back() => unawaited(Navigator.of(context).maybePop());

  /// Le parcours a changé hors de la saisie : fin d'annulation, ou purge de session.
  void _onState(CancelState? previous, CancelState next) {
    if (!mounted) return;
    if (previous?.rideId != null && next.rideId == null) {
      // Fin de session : l'écran ne montre plus rien, il se ferme.
      _text.clear();
      _back();
      return;
    }
    if (previous?.phase != CancelPhase.done && next.phase == CancelPhase.done) {
      Navigator.of(context).pop();
      widget.onCancelled?.call();
      return;
    }
    // Motif vidé par le contrôleur (annulation enregistrée, refus) : le champ suit.
    if (next.reason != _text.text && next.reason.isEmpty) _text.clear();
  }

  @override
  Widget build(BuildContext context) {
    ref.listen<CancelState>(cancelControllerProvider, _onState);
    final CancelState state = ref.watch(cancelControllerProvider);
    final AppLocalizations l10n = AppLocalizations.of(context);
    final Widget screen = state.phase == CancelPhase.notCancellable
        ? _refused(l10n, state)
        : _form(context, l10n, state);
    // Pendant l'envoi, le geste « retour » du système ne ferme pas l'écran : le chauffeur
    // ne saurait pas si l'annulation est partie.
    return PopScope(canPop: state.phase != CancelPhase.sending, child: screen);
  }

  Widget _form(BuildContext context, AppLocalizations l10n, CancelState state) {
    final TextTheme theme = FidjuTypography.of(context);
    final bool sending = state.phase == CancelPhase.sending;
    final _Reason reason = _reasonLine(l10n, state);
    // Texte très agrandi : la raison (ou l'échec) défile avec le corps, sous le compteur, et
    // seuls les boutons restent fixés ; sinon elle est fixée au-dessus des boutons.
    final bool largeText = MediaQuery.textScalerOf(context).scale(14) / 14 > 1.3;
    final Widget reasonBlock = Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: <Widget>[
        _ReasonLine(icon: reason.icon, text: reason.text),
        if (reason.traceId != null) ...<Widget>[
          const SizedBox(height: FidjuSpacing.xs),
          Text(
            l10n.rideTrace(reason.traceId!),
            style: theme.bodySmall!.copyWith(color: FidjuColors.gray200),
          ),
        ],
      ],
    );
    return RideScaffold(
      scrollHint: true,
      banner: state.blockedByNetwork ? RideOfflineStrip(message: l10n.cancelOfflineBanner) : null,
      body: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: <Widget>[
          Align(
            alignment: AlignmentDirectional.centerStart,
            child: RideStatusPill(
              label: state.onSite ? l10n.rideStatusOnSite : l10n.rideStatusToPassenger,
            ),
          ),
          const SizedBox(height: FidjuSpacing.lg),
          RideDarkCard(
            children: <Widget>[
              Text(
                l10n.ridePickupTitle,
                style: theme.bodySmall!.copyWith(color: FidjuColors.gray200),
              ),
              const SizedBox(height: FidjuSpacing.xs),
              Text(
                state.pickupLabel ?? l10n.ridePickupUnknown,
                style: theme.headlineLarge!.copyWith(color: FidjuColors.white),
              ),
              if (state.passengerName != null) ...<Widget>[
                const SizedBox(height: FidjuSpacing.xs),
                Text(
                  l10n.ridePassenger(state.passengerName!),
                  style: theme.bodyLarge!.copyWith(color: FidjuColors.gray200),
                ),
              ],
            ],
          ),
          const SizedBox(height: FidjuSpacing.lg),
          Semantics(
            header: true,
            child: Text(
              l10n.cancelTitle,
              style: theme.headlineLarge!.copyWith(color: FidjuColors.white),
            ),
          ),
          const SizedBox(height: FidjuSpacing.md),
          ExcludeSemantics(
            child: Text(
              l10n.cancelReasonLabel,
              style: theme.labelMedium!.copyWith(color: FidjuColors.gray200),
            ),
          ),
          const SizedBox(height: FidjuSpacing.sm),
          Semantics(
            label: l10n.cancelReasonLabel,
            textField: true,
            child: TextField(
              controller: _text,
              enabled: !sending && !state.reasonLocked,
              minLines: 2,
              maxLines: 5,
              keyboardType: TextInputType.multiline,
              textCapitalization: TextCapitalization.sentences,
              // Le motif est une donnée personnelle possible : le clavier ne l'apprend pas.
              enableIMEPersonalizedLearning: false,
              // Limite en unités UTF-16, comme le compteur et le contrat (`maxLength` : 500) ;
              // un texte collé trop long est coupé à 500.
              inputFormatters: <TextInputFormatter>[
                TextInputFormatter.withFunction(
                  (TextEditingValue oldValue, TextEditingValue newValue) =>
                      newValue.text.length <= cancelReasonMaxLength
                      ? newValue
                      : TextEditingValue(
                          text: newValue.text.substring(0, cancelReasonMaxLength),
                          selection: const TextSelection.collapsed(offset: cancelReasonMaxLength),
                        ),
                ),
              ],
              onChanged: _controller.setReason,
              style: theme.bodyLarge!.copyWith(color: FidjuColors.black),
              decoration: InputDecoration(
                hintText: l10n.cancelReasonPlaceholder,
                hintStyle: theme.bodyLarge!.copyWith(color: FidjuColors.gray600),
                filled: true,
                fillColor: FidjuColors.white,
                contentPadding: const EdgeInsets.all(FidjuSpacing.lg),
                border: _border(FidjuColors.white),
                enabledBorder: _border(FidjuColors.white),
                disabledBorder: _border(FidjuColors.gray600),
                focusedBorder: _border(FidjuColors.yellow),
              ),
            ),
          ),
          const SizedBox(height: FidjuSpacing.xs),
          Align(
            alignment: AlignmentDirectional.centerEnd,
            child: Text(
              l10n.cancelCounter(state.reason.length),
              style: theme.bodySmall!.copyWith(color: FidjuColors.gray200),
            ),
          ),
          if (largeText) ...<Widget>[
            const SizedBox(height: FidjuSpacing.md),
            reasonBlock,
          ],
        ],
      ),
      actions: <Widget>[
        // À 130 % et moins, la raison est fixée au-dessus des boutons, jamais sous eux ni
        // derrière le défilement du corps : elle se lit en entier, y compris sans réseau.
        if (!largeText) reasonBlock,
        // Jaune, jamais rouge : le rouge est réservé à l'alerte (charte).
        RideButton(
          label: sending ? l10n.cancelConfirmSending : l10n.cancelConfirm,
          busy: sending,
          onPressed: state.canConfirm ? () => unawaited(_controller.confirm()) : null,
        ),
        RideButton(
          label: l10n.cancelBack,
          secondary: true,
          onPressed: sending ? null : _back,
        ),
      ],
    );
  }

  static OutlineInputBorder _border(Color color) => OutlineInputBorder(
    borderRadius: BorderRadius.circular(FidjuRadii.field),
    borderSide: BorderSide(color: color, width: 3),
  );

  /// Raison écrite sous le champ : sans réseau, puis le dernier échec, puis motif vide ou prêt.
  _Reason _reasonLine(AppLocalizations l10n, CancelState state) {
    if (state.blockedByNetwork) {
      // Motif verrouillé : une demande est partie sans réponse. Une coupure n'y prouve
      // pas que le cœur n'a rien reçu : jamais « le passager n'est pas prévenu ».
      if (state.reasonLocked) {
        return _Reason(Icons.wifi_off_outlined, l10n.cancelOfflineUncertain);
      }
      return _Reason(Icons.wifi_off_outlined, l10n.cancelOfflineReason);
    }
    final CancelFailure? failure = state.failure;
    if (failure != null) {
      return _Reason(Icons.error_outline, cancelFailureText(l10n, failure), traceId: state.traceId);
    }
    // Motif verrouillé, réseau revenu, aucune réponse reçue : l'annulation n'est pas confirmée.
    // « Le passager sera prévenu » serait faux ; même texte et même pictogramme que l'échec
    // « cœur occupé » (maquette « annulation non confirmée »).
    if (state.reasonLocked) return _Reason(Icons.error_outline, l10n.cancelFailureBusy);
    if (state.reasonEmpty) return _Reason(Icons.info_outline, l10n.cancelReasonEmpty);
    return _Reason(Icons.check, l10n.cancelReady);
  }

  /// « Annulation impossible » (`409 RIDE_NOT_CANCELLABLE`) : gabarit « formulaire » comme
  /// les autres refus ; l'app a relu la course, « Revenir à la course » en montre l'état.
  Widget _refused(AppLocalizations l10n, CancelState state) => ServiceScaffold(
    body: ServiceNotice(
      icon: Icons.info_outline,
      iconColor: FidjuColors.black,
      title: l10n.cancelRefusedTitle,
      text: l10n.cancelRefusedText,
      extra: l10n.cancelRefusedNext,
      traceId: state.traceId,
    ),
    actions: <Widget>[ServiceButton(label: l10n.cancelBack, onPressed: _back)],
  );
}

/// Texte d'un échec de l'annulation, d'après le fichier de traduction. Les refus de session,
/// de droit et de course inconnue reprennent les textes de l'écran de la course.
String cancelFailureText(AppLocalizations l10n, CancelFailure failure) => switch (failure) {
  CancelFailure.sessionRequired => l10n.rideFailureSessionRequired,
  CancelFailure.forbidden => l10n.rideFailureForbidden,
  CancelFailure.notFound => l10n.rideFailureNotFound,
  CancelFailure.refused => l10n.cancelFailureRefused,
  CancelFailure.serverBusy => l10n.cancelFailureBusy,
  CancelFailure.inProgress => l10n.cancelFailureInProgress,
  CancelFailure.unexpected => l10n.cancelFailureUnexpected,
};

class _Reason {
  const _Reason(this.icon, this.text, {this.traceId});

  final IconData icon;
  final String text;
  final String? traceId;
}

/// Raison sur le panneau noir : pictogramme jaune et phrase blanche, annoncée par les
/// lecteurs d'écran quand elle change.
class _ReasonLine extends StatelessWidget {
  const _ReasonLine({required this.icon, required this.text});

  final IconData icon;
  final String text;

  @override
  Widget build(BuildContext context) => Semantics(
    liveRegion: true,
    container: true,
    child: Row(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: <Widget>[
        ExcludeSemantics(child: Icon(icon, size: 24, color: FidjuColors.yellow)),
        const SizedBox(width: FidjuSpacing.md),
        Expanded(
          child: Text(
            text,
            style: FidjuTypography.of(
              context,
            ).bodyMedium!.copyWith(color: FidjuColors.white, fontWeight: FontWeight.w600),
          ),
        ),
      ],
    ),
  );
}
