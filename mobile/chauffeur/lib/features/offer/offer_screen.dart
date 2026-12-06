import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../l10n/generated/app_localizations.dart';
import '../service/widgets/service_scaffold.dart';
import 'offer_controller.dart';
import 'offer_format.dart';
import 'offer_messages.dart';
import 'offer_models.dart';
import 'offer_state.dart';
import 'widgets/offer_button.dart';
import 'widgets/offer_countdown.dart';

/// Fond des cartes sur le panneau noir.
const Color _card = Color(0xFF262626);

/// Écran « Course proposée » de l'app chauffeur, en portrait (maquette c_offre,
/// ADR 0056) : lieux de départ et d'arrivée, temps restant, montant dû et paiement,
/// puis « Accepter » (72 dp) et « Refuser » (64 dp).
///
/// Ne fait aucun appel réseau : tout passe par [OfferController]. L'écran ne sait ni
/// naviguer ni lire le WebSocket (parties suivantes) : il rend la main à l'appelant.
///
/// - [onAccepted] reçoit l'identifiant de la course une fois l'acceptation confirmée
///   par le cœur ;
/// - [onClosed] est appelé par « Retour » quand la proposition est finie (refusée,
///   délai écoulé, plus disponible, aucune) : l'appelant revient à Disponible et y
///   écrit [offerOutcomeMessage].
///
/// Pas de carte (aucune fausse carte), pas de pastille d'origine ni de prénom du
/// client : le contrat ne les sert pas dans `DispatchOffer`.
class OfferScreen extends ConsumerWidget {
  const OfferScreen({super.key, required this.onAccepted, required this.onClosed});

  final void Function(String rideId) onAccepted;
  final void Function(OfferOutcome outcome) onClosed;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    ref.listen<OfferState>(offerControllerProvider, (OfferState? previous, OfferState next) {
      if (previous?.phase != OfferPhase.accepted &&
          next.phase == OfferPhase.accepted &&
          next.rideId != null) {
        onAccepted(next.rideId!);
      }
    });
    final OfferState state = ref.watch(offerControllerProvider);
    final OfferController controller = ref.read(offerControllerProvider.notifier);
    final AppLocalizations l10n = AppLocalizations.of(context);

    Widget scaffold({required Widget body, List<Widget> actions = const <Widget>[]}) =>
        ServiceScaffold(dark: true, scrollHint: true, body: body, actions: actions);

    switch (state.phase) {
      case OfferPhase.loading:
        return scaffold(body: _Busy(message: l10n.offerLoading));
      case OfferPhase.loadFailed:
        return scaffold(
          body: _Notice(
            icon: state.offline ? Icons.wifi_off_outlined : Icons.error_outline,
            text: _loadFailedText(l10n, state),
            reference: state.traceId,
          ),
          actions: <Widget>[
            OfferButton(label: l10n.offerRefresh, primary: true, onPressed: controller.reload),
          ],
        );
      case OfferPhase.accepted:
        return scaffold(
          body: _Notice(icon: Icons.check_circle_outline, text: l10n.offerAccepted),
        );
      case OfferPhase.none:
      case OfferPhase.declined:
      case OfferPhase.expired:
      case OfferPhase.unavailable:
        final OfferOutcome outcome = state.outcome!;
        return scaffold(
          body: _Notice(icon: Icons.info_outline, text: offerOutcomeMessage(l10n, outcome)),
          actions: <Widget>[
            OfferButton(label: l10n.offerBack, primary: true, onPressed: () => onClosed(outcome)),
          ],
        );
      case OfferPhase.offered:
      case OfferPhase.sending:
        return _offered(context, l10n, state, controller, scaffold);
    }
  }

  String _loadFailedText(AppLocalizations l10n, OfferState state) {
    if (state.offline) return l10n.offerLoadFailedOffline;
    final OfferFailure? failure = state.failure;
    if (failure == OfferFailure.sessionRequired || failure == OfferFailure.forbidden) {
      return offerFailureMessage(l10n, failure!)!;
    }
    return l10n.offerLoadFailed;
  }

  Widget _offered(
    BuildContext context,
    AppLocalizations l10n,
    OfferState state,
    OfferController controller,
    Widget Function({required Widget body, List<Widget> actions}) scaffold,
  ) {
    final DispatchOffer offer = state.offer!;
    final bool sending = state.phase == OfferPhase.sending;
    final String? failureText = state.failure == null
        ? null
        : offerFailureMessage(l10n, state.failure!);
    // Acceptation partie sans réponse : texte neutre, jamais « la course passe à un autre
    // tricycle » ni « votre réponse n'est pas partie » (le cœur a pu l'enregistrer).
    final String? reasonText = state.acceptPending
        ? (state.offline ? l10n.offerAcceptPendingOffline : l10n.offerAcceptPending)
        : state.offline
        ? l10n.offerOfflineReason
        : failureText;
    // En suspens, le texte du suspens couvre « panne du cœur » et « en cours de traitement »
    // (voulu) ; seules les erreurs qui demandent une action du chauffeur s'y ajoutent
    // (session, téléphone refusé, refus inconnu, erreur interne), sans quitter le suspens.
    final bool showExtra =
        state.acceptPending &&
        failureText != null &&
        state.failure != OfferFailure.serverBusy &&
        state.failure != OfferFailure.inProgress;
    return scaffold(
      body: _OfferBody(offer: offer, remaining: state.remaining, share: state.remainingShare),
      actions: <Widget>[
        if (reasonText != null)
          _Reason(
            icon: state.acceptPending
                ? Icons.hourglass_top
                : state.offline
                ? Icons.wifi_off_outlined
                : Icons.error_outline,
            text: reasonText,
            reference: state.acceptPending || state.offline ? null : state.traceId,
          ),
        if (showExtra)
          _Reason(
            icon: Icons.error_outline,
            text: failureText!,
            reference: state.traceId,
          ),
        OfferButton(
          // Acceptation en suspens : le même geste sert à vérifier (rejeu, même clé).
          label: state.acceptPending ? l10n.offerVerify : l10n.offerAccept,
          primary: true,
          busy: sending && state.gesture == OfferGesture.accept,
          onPressed: state.canAccept ? controller.accept : null,
        ),
        OfferButton(
          label: l10n.offerDecline,
          busy: sending && state.gesture == OfferGesture.decline,
          onPressed: state.canDecline ? controller.decline : null,
        ),
      ],
    );
  }
}

/// Corps de la proposition : titre, temps restant, lieux, montant et paiement.
class _OfferBody extends StatelessWidget {
  const _OfferBody({required this.offer, required this.remaining, required this.share});

  final DispatchOffer offer;
  final Duration remaining;
  final double share;

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final TextTheme text = FidjuTypography.of(context);
    final int? price = offer.priceXof;
    final String? payment = switch (offer.paymentMethod) {
      OfferPaymentMethod.wave => l10n.offerPaymentWave,
      OfferPaymentMethod.orangeMoney => l10n.offerPaymentOrangeMoney,
      OfferPaymentMethod.cash => l10n.offerPaymentCash,
      null => null,
    };
    final bool stacked =
        MediaQuery.textScalerOf(context).scale(1) > 1.15 || (price != null && price >= 1000);
    final Widget amountTile = _Tile(
      label: l10n.offerAmountLabel,
      value: price == null ? '' : l10n.offerAmountValue(formatXof(price)),
    );
    final Widget paymentTile = _Tile(
      label: l10n.offerPaymentLabel,
      value: payment ?? '',
      caption: l10n.offerPaymentAfterRide,
    );
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: <Widget>[
        Semantics(
          header: true,
          child: Text(
            l10n.offerTitle,
            style: text.headlineLarge!.copyWith(color: FidjuColors.white),
          ),
        ),
        const SizedBox(height: FidjuSpacing.lg),
        OfferCountdown(remaining: remaining, share: share),
        const SizedBox(height: FidjuSpacing.lg),
        _RouteCard(offer: offer),
        if (price != null || payment != null) ...<Widget>[
          const SizedBox(height: FidjuSpacing.md),
          // Texte agrandi ou montant à quatre chiffres : les cartes s'empilent, le montant
          // (« 1\u00a0400\u00a0FCFA ») ne se coupe pas.
          if (stacked) ...<Widget>[
            if (price != null) amountTile,
            if (price != null && payment != null) const SizedBox(height: FidjuSpacing.md),
            if (payment != null) paymentTile,
          ] else
            Row(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: <Widget>[
                if (price != null) Expanded(child: amountTile),
                if (price != null && payment != null) const SizedBox(width: FidjuSpacing.md),
                if (payment != null) Expanded(child: paymentTile),
              ],
            ),
        ],
      ],
    );
  }
}

/// Carte du trajet : prise en charge (avec distance et temps d'arrivée) puis arrivée.
class _RouteCard extends StatelessWidget {
  const _RouteCard({required this.offer});

  final DispatchOffer offer;

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final int? meters = offer.pickupDistanceMeters;
    final int? seconds = offer.pickupEtaSeconds;
    final String? fromYou = meters == null && seconds == null
        ? null
        : l10n.offerFromYou(
            <String>[
              if (meters != null) formatDistance(meters),
              if (seconds != null) formatMinutes(seconds),
            ].join('\u00a0· '),
          );
    final OfferPlace? dropoff = offer.dropoff;
    return Container(
      padding: const EdgeInsets.all(FidjuSpacing.lg),
      decoration: BoxDecoration(
        color: _card,
        borderRadius: BorderRadius.circular(FidjuRadii.card),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: <Widget>[
          _Stop(
            label: l10n.offerPickupLabel,
            place: offer.pickup.label ?? l10n.offerPlaceUnnamed,
            dot: FidjuColors.white,
            detail: fromYou,
          ),
          if (dropoff != null) ...<Widget>[
            const SizedBox(height: FidjuSpacing.lg),
            _Stop(
              label: l10n.offerDropoffLabel,
              place: dropoff.label ?? l10n.offerPlaceUnnamed,
              dot: const Color(0xFF4CC364),
            ),
          ],
        ],
      ),
      // Rien d'autre : ni nom, ni numéro, ni identifiant du passager (ADR 0019, 0069).
    );
  }
}

class _Stop extends StatelessWidget {
  const _Stop({required this.label, required this.place, required this.dot, this.detail});

  final String label;
  final String place;
  final Color dot;
  final String? detail;

  @override
  Widget build(BuildContext context) {
    final TextTheme text = FidjuTypography.of(context);
    return Row(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: <Widget>[
        Padding(
          padding: const EdgeInsets.only(top: FidjuSpacing.sm),
          child: ExcludeSemantics(
            child: Container(
              width: 16,
              height: 16,
              decoration: BoxDecoration(color: dot, shape: BoxShape.circle),
            ),
          ),
        ),
        const SizedBox(width: FidjuSpacing.md),
        Expanded(
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: <Widget>[
              Text(
                label,
                style: text.bodySmall!.copyWith(
                  color: FidjuColors.gray200,
                  letterSpacing: 0.8,
                  fontWeight: FontWeight.w700,
                ),
              ),
              Text(place, style: text.titleLarge!.copyWith(color: FidjuColors.white)),
              if (detail != null)
                Text(detail!, style: text.bodyMedium!.copyWith(color: FidjuColors.gray200)),
            ],
          ),
        ),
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
    final TextTheme text = FidjuTypography.of(context);
    return Container(
      padding: const EdgeInsets.all(FidjuSpacing.lg),
      decoration: BoxDecoration(
        color: _card,
        borderRadius: BorderRadius.circular(FidjuRadii.card),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: <Widget>[
          Text(label, style: text.bodyMedium!.copyWith(color: FidjuColors.gray200)),
          Text(value, style: text.headlineLarge!.copyWith(color: FidjuColors.white)),
          if (caption != null)
            Text(caption!, style: text.bodyMedium!.copyWith(color: FidjuColors.gray200)),
        ],
      ),
    );
  }
}

/// Raison écrite au-dessus des boutons : pictogramme jaune et phrase blanche,
/// annoncée par les lecteurs d'écran quand elle change.
class _Reason extends StatelessWidget {
  const _Reason({required this.icon, required this.text, this.reference});

  final IconData icon;
  final String text;

  /// Identifiant de trace du cœur, à donner au support.
  final String? reference;

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final TextTheme theme = FidjuTypography.of(context);
    return Semantics(
      liveRegion: true,
      container: true,
      child: Padding(
        padding: const EdgeInsets.only(bottom: FidjuSpacing.sm),
        child: Row(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: <Widget>[
            ExcludeSemantics(child: Icon(icon, size: 24, color: FidjuColors.yellow)),
            const SizedBox(width: FidjuSpacing.md),
            Expanded(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: <Widget>[
                  Text(
                    text,
                    style: theme.bodyMedium!.copyWith(
                      color: FidjuColors.white,
                      fontWeight: FontWeight.w600,
                    ),
                  ),
                  if (reference != null)
                    Text(
                      l10n.offerSupportReference(reference!),
                      style: theme.bodySmall!.copyWith(color: FidjuColors.gray200),
                    ),
                ],
              ),
            ),
          ],
        ),
      ),
    );
  }
}

/// Carte d'information du panneau noir (lecture impossible, fin de proposition).
class _Notice extends StatelessWidget {
  const _Notice({required this.icon, required this.text, this.reference});

  final IconData icon;
  final String text;
  final String? reference;

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final TextTheme theme = FidjuTypography.of(context);
    return Semantics(
      liveRegion: true,
      container: true,
      child: Container(
        padding: const EdgeInsets.all(FidjuSpacing.lg),
        decoration: BoxDecoration(
          color: _card,
          borderRadius: BorderRadius.circular(FidjuRadii.card),
        ),
        child: Row(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: <Widget>[
            ExcludeSemantics(child: Icon(icon, size: 28, color: FidjuColors.white)),
            const SizedBox(width: FidjuSpacing.md),
            Expanded(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: <Widget>[
                  Text(text, style: theme.bodyLarge!.copyWith(color: FidjuColors.white)),
                  if (reference != null)
                    Text(
                      l10n.offerSupportReference(reference!),
                      style: theme.bodySmall!.copyWith(color: FidjuColors.gray200),
                    ),
                ],
              ),
            ),
          ],
        ),
      ),
    );
  }
}

class _Busy extends StatelessWidget {
  const _Busy({required this.message});

  final String message;

  @override
  Widget build(BuildContext context) => Padding(
    padding: const EdgeInsets.only(top: FidjuSpacing.xxxl),
    child: Center(
      child: Semantics(
        liveRegion: true,
        label: message,
        child: Column(
          mainAxisSize: MainAxisSize.min,
          children: <Widget>[
            const CircularProgressIndicator(color: FidjuColors.yellow),
            const SizedBox(height: FidjuSpacing.lg),
            Text(
              message,
              textAlign: TextAlign.center,
              style: FidjuTypography.of(context).bodyLarge!.copyWith(color: FidjuColors.white),
            ),
          ],
        ),
      ),
    ),
  );
}
