import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../l10n/generated/app_localizations.dart';
import '../offer/offer_controller.dart';
import '../offer/offer_state.dart';
import '../ride/ride_screen.dart' show RideDarkCard, RideStatusPill;
import '../ride/widgets/offline_strip.dart';
import '../ride/widgets/ride_button.dart';
import '../ride/widgets/ride_scaffold.dart';
import '../service/widgets/service_button.dart';
import '../service/widgets/service_notice.dart';
import '../service/widgets/service_scaffold.dart';
import 'lost_report.dart';
import 'report_controller.dart';
import 'report_gateway.dart';
import 'report_state.dart';

/// Ouvre l'écran « Signaler un passager » de la course [rideId] par-dessus l'écran d'origine
/// (« Course payée », ou « Disponible » après l'annulation).
///
/// [fromNotice] : ouvert par « Refaire le signalement » de l'avis de « Disponible »
/// (proposition 66) ; le bouton secondaire dit alors « Revenir à Disponible ».
///
/// Remet le parcours à une saisie vide AVANT de poser l'écran : jamais le texte d'un
/// signalement précédent. À l'enregistrement, l'écran se ferme ; l'écran d'origine affiche
/// son message en suivant [reportedRidesProvider].
Future<void> openReportScreen(
  BuildContext context, {
  required String rideId,
  required ReportOrigin origin,
  String? pickupLabel,
  bool fromNotice = false,
}) {
  ProviderScope.containerOf(context, listen: false)
      .read(reportControllerProvider.notifier)
      .open(rideId: rideId, origin: origin, pickupLabel: pickupLabel);
  // Écran d'origine : retiré avec le signalement si une course passe devant.
  final ModalRoute<Object?>? originRoute = ModalRoute.of(context);
  return Navigator.of(context).push(
    MaterialPageRoute<void>(
      builder: (BuildContext routeContext) =>
          ReportScreen(originRoute: originRoute, fromNotice: fromNotice),
    ),
  );
}

/// Signalement d'un passager par le chauffeur : texte libre de 1 à 2 000 caractères,
/// « Envoyer le signalement », ou refus 409, 403, 404 en gabarit « formulaire »
/// (L1-SAF-02, maquette : proposition 58 du README du design).
///
/// Ne fait aucun appel réseau : tout passe par [ReportController]. « Revenir à la course »
/// ferme l'écran sans rien envoyer. Aucune identité du passager n'est affichée.
class ReportScreen extends ConsumerStatefulWidget {
  const ReportScreen({super.key, this.originRoute, this.fromNotice = false});

  /// Saisie rouverte depuis l'avis de « Disponible ».
  final bool fromNotice;

  /// Route de l'écran d'origine. Quand elle est poussée par-dessus l'accueil (encaissement,
  /// paiement Wave), elle cacherait la course proposée ou attribuée : elle est retirée aussi.
  final ModalRoute<Object?>? originRoute;

  @override
  ConsumerState<ReportScreen> createState() => _ReportScreenState();
}

class _ReportScreenState extends ConsumerState<ReportScreen> {
  /// Gardé pour [dispose] : `ref` n'y est plus utilisable.
  late final ReportController _controller;

  /// Parcours auquel appartient cet écran : un autre écran ouvert depuis ne doit pas être vidé.
  late final int _session;

  final TextEditingController _text = TextEditingController();

  /// Garde le champ (et son focus) quand le gabarit change : l'ouverture du clavier replie la
  /// pastille et la carte, et sans cette clé le champ serait recréé et le clavier se fermerait.
  final GlobalKey _fieldKey = GlobalKey();

  /// Une proposition de course, ou une course attribuée par l'opérateur, est arrivée pendant
  /// la rédaction : elle passe devant, l'écran se ferme et le texte est perdu.
  bool _offerFirst = false;

  /// Course proposée ou attribuée qui ferme l'écran.
  String? _closingRideId;

  /// Avis « non confirmé » de cette course à l'ouverture de l'écran ; `null` : aucun. Gardé
  /// ici : un refus de la reprise ou une course attribuée peut l'effacer avant la fermeture.
  LostReport? _doubt;

  @override
  void initState() {
    super.initState();
    _controller = ref.read(reportControllerProvider.notifier);
    _session = _controller.session;
    _text.text = ref.read(reportControllerProvider).text;
    final LostReport? lost = ref.read(lostReportProvider);
    if (lost != null &&
        lost.kind == LostReportKind.unconfirmed &&
        lost.rideId == ref.read(reportControllerProvider).rideId) {
      _doubt = lost;
    }
  }

  @override
  void dispose() {
    _text.dispose();
    // Écran fermé : texte, clé et abonnements sont libérés. Hors de la destruction de
    // l'arbre : un provider ne se modifie pas pendant qu'il se défait.
    final ReportController controller = _controller;
    final int session = _session;
    scheduleMicrotask(() => controller.close(session: session));
    super.dispose();
  }

  void _back() => unawaited(Navigator.of(context).maybePop());

  /// Proposition ou course attribuée reçue (règle du rappel d'encaissement, `_CloseOnOffer`) :
  /// l'écran se ferme et vide le texte, sauf pendant un envoi, dont la réponse est attendue
  /// avant de fermer ([_onState]). Seule cette route est retirée.
  void _onOffer(OfferState? previous, OfferState next) {
    final bool arrived = next.isOffering || next.phase == OfferPhase.accepted;
    // Sur « Course payée », la course est déjà « acceptée » : une AUTRE course est une arrivée.
    final bool already =
        previous != null &&
        (previous.isOffering ||
            (previous.phase == OfferPhase.accepted && previous.rideId == next.rideId));
    if (!arrived || already) return;
    _offerFirst = true;
    _closingRideId = next.isOffering ? next.offer?.rideId : next.rideId;
    _closeForOffer();
  }

  void _closeForOffer() {
    if (!mounted || !_offerFirst) return;
    final ReportState report = ref.read(reportControllerProvider);
    if (report.phase == ReportPhase.sending) return;
    _offerFirst = false;
    // Le chauffeur saura au retour sur « Disponible » ce qu'est devenu le signalement. Le
    // texte n'est pas repris.
    final LostReport? lost = LostReport.of(report, closingRideId: _closingRideId);
    if (lost != null) ref.read(lostReportProvider.notifier).record(lost, retaken: _doubt);
    _text.clear();
    // Retrait direct, comme `_CloseOnOffer` : aucune image à attendre, la proposition est
    // montrée tout de suite (un post-frame que rien ne programme la laisserait cachée).
    final NavigatorState navigator = Navigator.of(context);
    final ModalRoute<Object?>? route = ModalRoute.of(context);
    if (route != null && route.isActive) navigator.removeRoute(route);
    // L'accueil (première route) n'est jamais retiré : il porte la course qui arrive.
    final ModalRoute<Object?>? origin = widget.originRoute;
    if (origin != null && origin.isActive && !origin.isFirst) navigator.removeRoute(origin);
  }

  /// Le parcours a changé hors de la saisie : fin d'envoi, ou purge de session.
  void _onState(ReportState? previous, ReportState next) {
    if (!mounted) return;
    if (previous?.rideId != null && next.rideId == null) {
      // Fin de session : l'écran ne montre plus rien, il se ferme. Après le prochain tour de
      // construction : pendant un envoi, le geste de retour n'est libre qu'une fois l'état purgé.
      _text.clear();
      WidgetsBinding.instance.addPostFrameCallback((Duration _) {
        if (mounted) _back();
      });
      return;
    }
    if (previous?.phase != ReportPhase.done && next.phase == ReportPhase.done) {
      // Une course attendait la réponse : l'écran d'origine est retiré avec celui-ci.
      if (_offerFirst) {
        _closeForOffer();
      } else {
        Navigator.of(context).pop();
      }
      return;
    }
    // Réponse reçue alors qu'une proposition attendait : l'écran se ferme (texte perdu).
    if (previous?.phase == ReportPhase.sending && next.phase != ReportPhase.sending) {
      _closeForOffer();
    }
    // Texte vidé par le contrôleur (signalement enregistré, refus) : le champ suit.
    if (next.text != _text.text && next.text.isEmpty) _text.clear();
  }

  @override
  Widget build(BuildContext context) {
    ref.listen<ReportState>(reportControllerProvider, _onState);
    ref.listen<OfferState>(offerControllerProvider, _onOffer);
    final ReportState state = ref.watch(reportControllerProvider);
    final AppLocalizations l10n = AppLocalizations.of(context);
    final Widget screen = state.phase == ReportPhase.declined
        ? _declined(l10n, state)
        : _form(context, l10n, state);
    // Pendant l'envoi, le geste « retour » du système ne ferme pas l'écran : le chauffeur
    // ne saurait pas si le signalement est parti.
    return PopScope(canPop: state.phase != ReportPhase.sending, child: screen);
  }

  Widget _form(BuildContext context, AppLocalizations l10n, ReportState state) {
    final TextTheme theme = FidjuTypography.of(context);
    final bool sending = state.phase == ReportPhase.sending;
    final bool cancelled = state.origin == ReportOrigin.cancelled;
    final _Reason reason = _reasonLine(l10n, state);
    // Texte agrandi (130 % et plus) ou clavier ouvert : la pastille et la carte « Prise en
    // charge » se replient, et TOUT l'écran défile, boutons compris, pour que le champ garde
    // ses trois lignes. Sans réseau, à 100 %, seule la carte se replie et les espacements se
    // resserrent : le champ tient entier sous le bandeau. La raison (ou l'échec) suit alors le
    // compteur ; sinon elle est fixée au-dessus des boutons.
    final bool largeText = MediaQuery.textScalerOf(context).scale(14) / 14 >= 1.15;
    final bool keyboard = MediaQuery.viewInsetsOf(context).bottom > 0;
    final bool collapse = largeText || keyboard;
    // Au-delà de 130 % avec le clavier ouvert, le titre et l'aide, déjà lus, se replient aussi :
    // le champ reste visible pendant la saisie (l'aide reste lue avec le champ, `hint`).
    final bool typingLarge = keyboard && MediaQuery.textScalerOf(context).scale(14) / 14 > 1.31;
    final bool tight = state.blockedByNetwork;
    final bool scrollAll = collapse || tight;
    final double gap = scrollAll ? FidjuSpacing.md : FidjuSpacing.lg;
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
      scrollAll: scrollAll,
      banner: state.blockedByNetwork ? RideOfflineStrip(message: l10n.reportOfflineBanner) : null,
      body: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: <Widget>[
          if (!collapse) ...<Widget>[
            Align(
              alignment: AlignmentDirectional.centerStart,
              child: RideStatusPill(
                label: cancelled ? l10n.reportStatusCancelled : l10n.rideStatusPaid,
                paid: !cancelled,
                muted: cancelled,
              ),
            ),
            SizedBox(height: gap),
          ],
          // Seul le repère de prise en charge est rappelé : ni nom, ni identifiant du passager.
          if (state.pickupLabel != null && !collapse && !tight) ...<Widget>[
            RideDarkCard(
              children: <Widget>[
                Text(
                  l10n.ridePickupTitle,
                  style: theme.bodySmall!.copyWith(color: FidjuColors.gray200),
                ),
                const SizedBox(height: FidjuSpacing.xs),
                Text(
                  state.pickupLabel!,
                  style: theme.headlineLarge!.copyWith(color: FidjuColors.white),
                ),
              ],
            ),
            SizedBox(height: gap),
          ],
          if (!typingLarge) ...<Widget>[
            Semantics(
              header: true,
              child: Text(
                l10n.reportTitle,
                style: theme.headlineLarge!.copyWith(color: FidjuColors.white),
              ),
            ),
            const SizedBox(height: FidjuSpacing.md),
          ],
          ExcludeSemantics(
            child: Text(
              l10n.reportFieldLabel,
              style: theme.labelMedium!.copyWith(color: FidjuColors.white),
            ),
          ),
          const SizedBox(height: FidjuSpacing.xs),
          // Ligne d'aide permanente (et non un exemple dans le champ) : lue avec le champ.
          if (!typingLarge)
            ExcludeSemantics(
              child: Text(
                l10n.reportHelp,
                style: theme.bodyMedium!.copyWith(color: FidjuColors.gray200),
              ),
            ),
          const SizedBox(height: FidjuSpacing.sm),
          Semantics(
            label: l10n.reportFieldLabel,
            hint: l10n.reportHelp,
            textField: true,
            child: TextField(
              key: _fieldKey,
              controller: _text,
              enabled: !sending && !state.textLocked,
              minLines: 3,
              maxLines: 6,
              keyboardType: TextInputType.multiline,
              textCapitalization: TextCapitalization.sentences,
              // Le texte parle d'une personne : le clavier ne l'apprend pas, ne le corrige
              // pas et ne le suggère pas.
              enableIMEPersonalizedLearning: false,
              enableSuggestions: false,
              autocorrect: false,
              // Aucun service de saisie automatique du système (mots de passe, profils) sur ce champ.
              autofillHints: null,
              // Limite en points de code, comme le compteur, le contrat et le cœur ; un texte
              // collé trop long est coupé à 2 000.
              inputFormatters: <TextInputFormatter>[
                TextInputFormatter.withFunction((TextEditingValue oldValue, TextEditingValue newValue) {
                  final String clamped = clampReportText(newValue.text);
                  if (clamped == newValue.text) return newValue;
                  return TextEditingValue(
                    text: clamped,
                    selection: TextSelection.collapsed(offset: clamped.length),
                  );
                }),
              ],
              onChanged: _controller.setText,
              style: theme.bodyLarge!.copyWith(color: FidjuColors.black),
              decoration: InputDecoration(
                hintText: l10n.reportPlaceholder,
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
              l10n.reportCounter(state.length),
              style: theme.bodySmall!.copyWith(color: FidjuColors.gray200),
            ),
          ),
          if (scrollAll) ...<Widget>[
            const SizedBox(height: FidjuSpacing.md),
            reasonBlock,
          ],
        ],
      ),
      actions: <Widget>[
        // À 130 % et moins, la raison est fixée au-dessus des boutons, jamais sous eux ni
        // derrière le défilement du corps : elle se lit en entier, y compris sans réseau.
        if (!scrollAll) reasonBlock,
        // Jaune, jamais rouge : le rouge est réservé à l'alerte (charte).
        RideButton(
          label: sending ? l10n.reportSendBusy : l10n.reportSend,
          busy: sending,
          onPressed: state.canSend ? () => unawaited(_controller.send()) : null,
        ),
        RideButton(
          label: widget.fromNotice ? l10n.lostReportBack : l10n.reportBack,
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

  /// Raison écrite sous le champ : envoi en cours, sans réseau, puis le dernier échec, puis
  /// texte vide ou prêt.
  _Reason _reasonLine(AppLocalizations l10n, ReportState state) {
    if (state.phase == ReportPhase.sending) {
      return _Reason(Icons.hourglass_empty, l10n.reportSendingText);
    }
    if (state.blockedByNetwork) {
      // Texte verrouillé : une demande est partie sans réponse. Une coupure n'y prouve pas
      // que le cœur n'a rien reçu : jamais « rien n'a été envoyé ».
      if (state.textLocked) {
        return _Reason(Icons.wifi_off_outlined, l10n.reportOfflineUncertain);
      }
      return _Reason(Icons.wifi_off_outlined, l10n.reportOfflineReason);
    }
    final ReportFailure? failure = state.failure;
    if (failure != null) {
      return _Reason(Icons.error_outline, reportFailureText(l10n, failure), traceId: state.traceId);
    }
    // Texte verrouillé, réseau revenu, aucune réponse reçue : le signalement n'est pas
    // confirmé ; même texte et même pictogramme que l'échec « cœur occupé ».
    if (state.textLocked) return _Reason(Icons.error_outline, l10n.reportFailureBusy);
    if (state.textEmpty) return _Reason(Icons.info_outline, l10n.reportEmpty);
    return _Reason(Icons.check, l10n.reportReady);
  }

  /// Refus 409, 403 ou 404 : gabarit « formulaire » comme le refus de l'annulation ;
  /// « Revenir à la course » ferme l'écran, l'écran d'origine montre l'état à jour.
  Widget _declined(AppLocalizations l10n, ReportState state) {
    final (String title, String text) = switch (state.decline) {
      ReportDecline.forbidden => (l10n.reportForbiddenTitle, l10n.reportForbiddenText),
      ReportDecline.notFound => (l10n.reportNotFoundTitle, l10n.reportNotFoundText),
      ReportDecline.notReportable || null => (
        l10n.reportNotReportableTitle,
        l10n.reportNotReportableText,
      ),
    };
    return ServiceScaffold(
      body: ServiceNotice(
        icon: Icons.info_outline,
        iconColor: FidjuColors.black,
        title: title,
        text: text,
        extra: state.declineUnconfirmed ? l10n.reportDeclinedUnconfirmed : l10n.reportDeclinedNext,
        traceId: state.traceId,
      ),
      actions: <Widget>[
        ServiceButton(
          label: widget.fromNotice ? l10n.lostReportBack : l10n.reportBack,
          onPressed: _back,
        ),
      ],
    );
  }
}

/// Texte d'un échec du signalement, d'après le fichier de traduction. Le refus de session
/// reprend le texte de l'écran de la course.
String reportFailureText(AppLocalizations l10n, ReportFailure failure) => switch (failure) {
  ReportFailure.sessionRequired => l10n.rideFailureSessionRequired,
  ReportFailure.refused => l10n.reportFailureRefused,
  ReportFailure.serverBusy => l10n.reportFailureBusy,
  ReportFailure.inProgress => l10n.reportFailureInProgress,
  ReportFailure.unexpected => l10n.reportFailureUnexpected,
  ReportFailure.refusedUnconfirmed => l10n.reportFailureRefusedUnconfirmed,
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
