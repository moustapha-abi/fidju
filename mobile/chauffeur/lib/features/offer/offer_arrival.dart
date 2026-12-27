import 'package:flutter/material.dart';

import 'offer_state.dart';

/// Règle commune aux écrans poussés par-dessus l'hôte des propositions (signalement, file
/// « En attente d'envoi ») : `OfferHost` écrit une proposition ou une attribution sous eux,
/// où elle serait invisible et pourrait expirer.
///
/// Vrai quand [next] apporte une proposition, ou une course acceptée ou attribuée, que
/// [previous] ne portait pas. Une course déjà acceptée (course en cours, « Course payée »)
/// n'est pas une arrivée ; une AUTRE course en est une.
bool offerArrivedInFront(OfferState? previous, OfferState next) {
  final bool arrived = next.isOffering || next.phase == OfferPhase.accepted;
  final bool already =
      previous != null &&
      (previous.isOffering || (previous.phase == OfferPhase.accepted && previous.rideId == next.rideId));
  return arrived && !already;
}

/// Retire la route de l'écran de [context], puis [originRoute], l'écran d'où il a été ouvert :
/// poussé par-dessus l'accueil (encaissement, paiement Wave), il cacherait aussi la course.
/// L'accueil (première route) n'est jamais retiré : il porte la course qui arrive.
///
/// Retrait direct, sans attendre d'image : la proposition est montrée tout de suite. Seules
/// ces routes sont retirées (pas celle qui serait au-dessus, comme une boîte de dialogue).
void removeRoutesForOffer(BuildContext context, {ModalRoute<Object?>? originRoute}) {
  final NavigatorState navigator = Navigator.of(context);
  final ModalRoute<Object?>? route = ModalRoute.of(context);
  if (route != null && route.isActive) navigator.removeRoute(route);
  if (originRoute != null && originRoute.isActive && !originRoute.isFirst) {
    navigator.removeRoute(originRoute);
  }
}
