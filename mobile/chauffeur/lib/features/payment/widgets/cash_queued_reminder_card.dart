import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../l10n/generated/app_localizations.dart';
import '../../offer/offer_controller.dart';
import '../../offer/offer_format.dart';
import '../../offer/offer_models.dart' show OfferPaymentMethod;
import '../../offer/offer_state.dart';
import '../../ride/ride_models.dart';
import '../cash_payment_screen.dart';
import '../cash_reminder.dart';

/// Fond de la carte (`#262626`, charte), comme les compteurs du jour.
const Color _cardColor = Color(0xFF262626);

/// Texte secondaire : `#B9BCB3` sur `#262626`, 7,86 (AA et AAA).
const Color _mutedColor = Color(0xFFB9BCB3);

/// Rappel, sur « Disponible », d'un encaissement en espèces encore en file (maquette
/// `rappelEnc`, état « file », proposition 52) : carte sombre à filet jaune, sans rouge,
/// d'au moins 64 dp. Elle ne désactive aucun bouton de l'écran.
///
/// Absente sans encaissement en file ; disparaît d'elle-même quand la file l'a envoyé.
/// Touchée, elle ouvre l'écran d'encaissement de la course (« Payée · en file »).
///
/// L'état « refusé », le rappel du kilométrage de fin et l'écran « course concernée »
/// complet ne sont pas portés ici (questions ouvertes 53 à 57).
class CashQueuedReminderCard extends ConsumerWidget {
  const CashQueuedReminderCard({super.key});

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    // Riverpod garde la dernière valeur d'un flux passé en erreur, et aussi pendant une
    // reconstruction (`invalidate` au changement de compte ou en fin de session) : tant que
    // le nouveau flux n'a rien émis, ou qu'il est en erreur, la carte n'affiche rien plutôt
    // qu'un rappel périmé ou celui du compte d'avant. Un flux ne repasse pas en chargement
    // entre deux émissions : le retour après une erreur n'est pas touché.
    final AsyncValue<QueuedCashReminder?> state = ref.watch(queuedCashReminderProvider);
    final QueuedCashReminder? reminder = (state.hasError || state.isLoading) ? null : state.value;
    if (reminder == null) return const SizedBox.shrink();
    final AppLocalizations l10n = AppLocalizations.of(context);
    final TextTheme text = FidjuTypography.of(context);
    final String amount = l10n.offerAmountValue(formatXof(reminder.amountXof));
    final String semantics = '${l10n.cashQueuedTitle}. ${l10n.cashReminderQueuedText} $amount. ${l10n.cashReminderSee}';
    return Padding(
      padding: const EdgeInsets.only(bottom: FidjuSpacing.md),
      child: Semantics(
        key: const ValueKey<String>('rappel-encaissement-en-file'),
        container: true,
        button: true,
        label: semantics,
        excludeSemantics: true,
        onTap: () => _open(context, reminder),
        child: ClipRRect(
          borderRadius: BorderRadius.circular(FidjuRadii.card),
          child: Material(
            color: _cardColor,
            child: InkWell(
              onTap: () => _open(context, reminder),
              child: ConstrainedBox(
                constraints: const BoxConstraints(minHeight: 64),
                child: IntrinsicHeight(
                  child: Row(
                    crossAxisAlignment: CrossAxisAlignment.stretch,
                    children: <Widget>[
                      const ColoredBox(color: FidjuColors.yellow, child: SizedBox(width: 5)),
                      Expanded(
                        child: Padding(
                          padding: const EdgeInsets.symmetric(horizontal: FidjuSpacing.mdPlus, vertical: FidjuSpacing.md),
                          child: Row(
                            crossAxisAlignment: CrossAxisAlignment.start,
                            children: <Widget>[
                              const ExcludeSemantics(
                                child: Icon(Icons.hourglass_top, color: FidjuColors.yellow, size: 26),
                              ),
                              const SizedBox(width: FidjuSpacing.md),
                              Expanded(
                                child: Column(
                                  crossAxisAlignment: CrossAxisAlignment.start,
                                  children: <Widget>[
                                    Text(
                                      l10n.cashQueuedTitle,
                                      style: text.bodyMedium!.copyWith(
                                        color: FidjuColors.white,
                                        fontSize: 17,
                                        fontWeight: FontWeight.w800,
                                        height: 1.2,
                                      ),
                                    ),
                                    const SizedBox(height: 2),
                                    Text(
                                      l10n.cashReminderQueuedText,
                                      style: text.bodyMedium!.copyWith(
                                        color: FidjuColors.white,
                                        fontSize: 15.5,
                                        fontWeight: FontWeight.w500,
                                        height: 1.3,
                                      ),
                                    ),
                                    const SizedBox(height: 2),
                                    Text(
                                      amount,
                                      style: text.bodySmall!.copyWith(
                                        color: _mutedColor,
                                        fontSize: 14,
                                        fontWeight: FontWeight.w600,
                                        fontFeatures: const <FontFeature>[FontFeature.tabularFigures()],
                                      ),
                                    ),
                                    const SizedBox(height: FidjuSpacing.xs),
                                    Align(
                                      alignment: AlignmentDirectional.centerEnd,
                                      child: Row(
                                        mainAxisSize: MainAxisSize.min,
                                        children: <Widget>[
                                          // Flexible : texte agrandi, le lien passe à la ligne au
                                          // lieu de déborder de la carte.
                                          Flexible(
                                            child: Text(
                                              l10n.cashReminderSee,
                                              textAlign: TextAlign.end,
                                              style: text.bodyMedium!.copyWith(
                                                color: FidjuColors.yellow,
                                                fontSize: 15.5,
                                                fontWeight: FontWeight.w800,
                                                decoration: TextDecoration.underline,
                                                decorationColor: FidjuColors.yellow,
                                              ),
                                            ),
                                          ),
                                          const Icon(Icons.chevron_right, color: FidjuColors.yellow, size: 24),
                                        ],
                                      ),
                                    ),
                                  ],
                                ),
                              ),
                            ],
                          ),
                        ),
                      ),
                    ],
                  ),
                ),
              ),
            ),
          ),
        ),
      ),
    );
  }

  /// Ouvre l'écran d'encaissement de la course : il retrouve l'encaissement en file par
  /// la course et affiche « Payée · en file ». La course passée est le modèle minimal
  /// (`TERMINEE`, espèces, montant parti) : l'écran la relit au cœur, ou s'en passe sans
  /// réseau. Au retour, le chauffeur retrouve « Disponible ». Si une proposition de course
  /// ou une attribution par l'opérateur arrive pendant la consultation, la route se ferme :
  /// la proposition passe devant ([_CloseOnOffer]).
  void _open(BuildContext context, QueuedCashReminder reminder) {
    final DriverRide ride = DriverRide(
      id: reminder.rideId,
      status: RideStatus.completed,
      amountDueXof: reminder.amountXof,
      paymentMethod: OfferPaymentMethod.cash,
    );
    unawaited(
      Navigator.of(context).push<void>(
        MaterialPageRoute<void>(
          builder: (BuildContext routeContext) => _CloseOnOffer(
            child: CashPaymentScreen(
              ride: ride,
              followPayment: true,
              onAvailable: () => Navigator.of(routeContext).pop(),
            ),
          ),
        ),
      ),
    );
  }
}

/// Ferme la route du rappel dès qu'une proposition de course arrive ou qu'une course est
/// attribuée par l'opérateur : `OfferHost` les écrit sous les routes poussées, où elles
/// seraient invisibles et pourraient expirer. Seule cette route est retirée (pas celle qui
/// serait au-dessus, comme une boîte de dialogue).
class _CloseOnOffer extends ConsumerWidget {
  const _CloseOnOffer({required this.child});

  final Widget child;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    ref.listen<OfferState>(offerControllerProvider, (OfferState? previous, OfferState next) {
      final bool arrived = next.isOffering || next.phase == OfferPhase.accepted;
      final bool already = previous != null && (previous.isOffering || previous.phase == OfferPhase.accepted);
      if (!arrived || already) return;
      final Route<Object?>? route = ModalRoute.of(context);
      if (route == null || !route.isActive) return;
      Navigator.of(context).removeRoute(route);
    });
    return child;
  }
}
