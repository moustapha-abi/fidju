/**
 * Module Paiement : espèces, Wave, Orange Money, webhooks.
 *
 * <p>L1-PAY-01, partie 1 : encaissement en espèces d'une course {@code TERMINEE} par le chauffeur attribué
 * ({@code POST /api/v1/payments/cash}, {@code recordCashPayment}). Le paiement est écrit au statut {@code SUCCEEDED}
 * (table {@code payments}, migration V21) et la course passe à {@code PAYEE} dans la même transaction, par l'API
 * publique du module Courses ({@link sn.fidju.ride.RidePaymentUpdates}), conformément à
 * {@code docs/conception/evenements-modules.md}, section 3.8. Contrôleur, service, dépôt, règles, idempotence et corps
 * de requête et de réponse restent en visibilité package.
 *
 * <p>L1-DRV-02, partie 1 : implémente la SPI {@link sn.fidju.driver.ShiftCollections} du module Chauffeurs
 * ({@code PaymentShiftCollections}) : nombre de courses d'un service payées en espèces, somme de leurs montants dus et
 * somme des montants déclarés à l'encaissement, base de la remise de caisse créée à la fermeture du service (ADR 0012,
 * {@code evenements-modules.md}, section 3.3) ; et, pour le récapitulatif d'un service (L1-DRV-01,
 * {@code getShiftSummary}), le total de ses paiements mobiles réussis ({@code PaymentRules.mobileMoneyCollected}).
 *
 * <p>L1-DRV-02, partie 2 : à l'encaissement en espèces, appel de l'API publique {@link sn.fidju.driver.CashHandovers} du
 * module Chauffeurs dans la même transaction : verrou du service de la course, refus si sa remise de caisse est validée
 * ({@code 409 CASH_HANDOVER_ALREADY_VALIDATED}, la course reste non payée), recalcul de la remise si elle attend sa
 * validation (ADR 0012, {@code evenements-modules.md}, section 3.8).
 *
 * <p>L1-DRV-02, question 40 (arbitrage du product owner titulaire du 6 novembre 2026, contrat 3.5.0) : le motif d'écart
 * ({@code Payment.discrepancyReason}) n'est rendu par une réponse REST qu'au chauffeur auteur de l'encaissement, au
 * gestionnaire de flotte et à l'administrateur ({@code PaymentReader}) ; la clé est absente pour tout autre lecteur.
 * La forme des messages du sujet de la course ({@code PaymentView.forRideTopic}) ne le porte jamais, pas plus que
 * {@code checkoutUrl} ({@code docs/api/websocket.md}, section 3.4), et le paiement
 * transmis au module Courses ({@link sn.fidju.ride.RidePaymentUpdates.SucceededPayment}) ne le contient pas. Toute
 * opération qui rend un {@code Payment} passe par {@code PaymentView.of(StoredPayment, PaymentReader)}.
 *
 * <p>L1-PAY-02, partie 1 : liste « Courses non payées » du back-office ({@code GET /api/v1/payments/unpaid-rides},
 * {@code listUnpaidRides}, ADR 0009) : courses {@code TERMINEE} sans paiement réussi, lues par l'API publique
 * {@link sn.fidju.ride.RideQueries} du module Courses (vue {@code Ride} de {@code getRide}), avec leur dernière
 * tentative de paiement ({@code PaymentView.of(StoredPayment, PaymentReader)}, motif d'écart selon le lecteur) et l'état
 * du délai d'attente ({@code PaymentRules.isOverdue} : échéance du paiement mobile atteinte, ou course en espèces dont
 * le service est fermé, lu par {@link sn.fidju.driver.ShiftQueries}). Aucune migration.
 *
 * <p>L1-PAY-01, partie 3 (sert L1-PAY-02) : consultation des paiements ({@code GET /api/v1/payments/{paymentId}},
 * {@code getPayment}, et {@code GET /api/v1/rides/{rideId}/payments}, {@code listRidePayments}), pour tous les rôles
 * du contrat sauf {@code TABLET}. Le périmètre est celui de la course, lue par l'API publique
 * {@link sn.fidju.ride.RideQueries#findParties} ({@code PaymentConsultationService}, {@code PaymentReader#canSeePaymentsOf}) :
 * le back-office voit tout ; le chauffeur, les paiements des courses qui lui sont attribuées depuis la tablette du
 * véhicule de la course ; le passager, ceux de sa course (le compte passager n'existe que pour une course commandée
 * depuis l'app, L1-RID-01 : une course hélée ou saisie par l'opérateur ne lui est pas visible). Hors périmètre ou inconnu : {@code 404 RESOURCE_NOT_FOUND}, comme {@code getRide}. Les
 * tentatives d'une course sont rendues par date de création croissante, en pages à curseur ({@code PaymentCursor}) ;
 * chaque paiement passe par {@code PaymentView.of(StoredPayment, PaymentReader)} (motif d'écart selon le lecteur).
 * L'accès du support est journalisé, identifiants seulement. Aucune migration.
 *
 * <p>L1-PAY-02, partie 3b : paramètres de paiement ({@code GET} et {@code PUT /api/v1/admin/payment/settings},
 * {@code getPaymentSettings} et {@code updatePaymentSettings}, contrat 3.14.0 ; {@code PaymentSettingsController},
 * {@code PaymentSettingsAdministration}, {@code PaymentSettingsStore}, migration V41). Délai d'attente du paiement
 * mobile sans valeur par défaut (absent, {@code null}, tant qu'aucune saisie n'a réussi, jamais remis à {@code null}
 * ensuite) et durée de séjour de {@code listUnpaidRides} (90 jours tant que rien n'est saisi, ADR 0061, décision 9),
 * lue à chaque requête par {@code UnpaidRideService} : la propriété {@code fidju.payment.unpaid-ride-listing-days} est
 * supprimée. Modification réservée à {@code ADMIN}, journalisée ({@code payment_settings_changes}), idempotence
 * facultative par {@link PaymentIdempotency}. Le délai saisi sert, depuis la partie 4, à poser l'échéance
 * {@code Ride.mobilePaymentDeadlineAt} à la fin d'une course en mode mobile : le module {@code payment} implémente la
 * SPI {@link sn.fidju.ride.MobilePaymentTimeouts} du module Courses ({@code PaymentMobileTimeout}), qui rend le délai en
 * vigueur à l'instant de {@code completeRide} (vide s'il n'a jamais été saisi) ; {@code ride} calcule l'échéance
 * ({@code RideRules.mobilePaymentDeadline}), l'écrit avec la transition et ne la modifie plus. La liste « Courses non
 * payées » la lit ({@code PaymentRules.isOverdue}) : une course dont l'échéance est atteinte est en retard. Partie 5 :
 * à cette échéance, le module {@code ride} émet {@code PAYMENT_TIMEOUT} (back-office seul) ; il y lit le statut de la
 * dernière tentative par la SPI {@link sn.fidju.ride.LastPaymentStatuses}, implémentée ici par {@code PaymentLastStatus}
 * (table {@code payments}).
 *
 * <p>L1-RID-03 (issue #561) : déclaration « payé par Wave » par le QR fixe du marchand ({@code POST
 * /api/v1/rides/{rideId}/payments/wave-qr}, {@code declareWaveQrPayment}, contrat 3.21.0, ADR 0081 et ADR 0082), pour une
 * course {@code TERMINEE} de toute origine attribuée au chauffeur appelant, sur le véhicule de sa tablette. Le paiement
 * est écrit {@code SUCCEEDED} (mode {@code WAVE}, canal {@code MERCHANT_QR_DECLARATION}, migration V53) et la course
 * passe à {@code PAYEE} dans la même transaction, comme l'encaissement en espèces ; le montant déclaré doit être le
 * montant dû ({@code 422 PAYMENT_AMOUNT_MISMATCH}) ; les paiements Wave en ligne {@code PENDING} de la course sont
 * annulés dans la même transaction ({@code PaymentRepository#cancelPendingWaveOfRide}) et transmis au module Courses,
 * qui publie {@code PAYMENT_STATUS_CHANGED} avant {@code PAYMENT_RECEIVED} ({@link
 * sn.fidju.ride.RidePaymentUpdates.SucceededPayment#cancelledPayments}). Aucun appel à la remise de caisse : seules les
 * espèces y entrent. Une déclaration reçue après la fermeture du service, après la validation de la remise, ou rejouée
 * sous un autre chauffeur n'a aucune règle propre (question 79 du contrat, à décider).
 *
 * <p>L1-PAY-02, paiement Wave en ligne, première partie ({@code POST /api/v1/payments/mobile-money},
 * {@code initiateMobileMoneyPayment}, {@code MobileMoneyPaymentService}, migration V63) : session créée par
 * {@code WaveCheckoutGateway} pour le montant dû, paiement {@code PENDING}, course mise à jour par
 * {@link sn.fidju.ride.RidePaymentUpdates#applyPendingPayment}. L'encaissement en espèces annule désormais ce paiement
 * en attente, comme la déclaration par le QR fixe. Fermé tant qu'aucun fournisseur n'est configuré.
 * Une course prévue en espèces peut être payée ainsi (contrat 3.34.0, question 123, option C) : tant que ce paiement
 * est {@code PENDING} et sa session non expirée, la fermeture du service est refusée ({@code PaymentPendingWaveRides},
 * SPI {@link sn.fidju.driver.ShiftWavePayments}).
 *
 * <p>L1-PAY-02, notification serveur de Wave ({@code POST /api/v1/payments/webhooks/wave}, {@code receiveWaveWebhook},
 * migration V66) : route sans jeton, signature du corps brut ({@code WaveSignatureVerifier}), traitement idempotent par
 * identifiant d'événement ({@code WaveWebhookService}) ; succès, échec et confirmation tardive, mise en rapprochement
 * interne ({@code payments.reconciliation_required_at}).
 *
 * <p>L1-PAY-03, partie 1 : {@code createRefund} et {@code listRefunds} ({@code RefundController}, {@code RefundService},
 * migration V74), remboursement total seulement ; réservation validée avant l'appel à la passerelle
 * ({@code WaveRefundGateway}, bouchon ou fermée), {@code UNCONFIRMED} à la reprise ({@code RefundRecovery}),
 * remboursements réussis sur le reçu, événement {@link RefundSucceeded}.
 *
 * <p>L1-PAY-03, saisie de l'issue : {@code recordRefundOutcome} ({@code POST /api/v1/refunds/{refundId}/outcome},
 * support seul, migration V79), ouverte pour un remboursement {@code UNCONFIRMED} dont les renvois sont épuisés
 * ({@code supportCheckRequiredAt}).
 *
 * <p>Pas encore : renvoi d'une demande sans réponse (qui renseignera {@code supportCheckRequiredAt}), alerte
 * {@code REFUND_UNCONFIRMED}, résultat d'un remboursement notifié, {@code getRefund}, SMS du remboursement.
 *
 * <p>L1-PAY-04, partie 1 : reçu d'une course {@code PAYEE} ({@code GET /api/v1/rides/{rideId}/receipt},
 * {@code getRideReceipt}, {@code PaymentReceiptService}), enregistré une fois par course dans {@code payment_receipts}
 * (migration V61) : à la réception de {@link sn.fidju.ride.RideStatusChanged} vers {@code PAYEE}
 * ({@code PaymentReceiptCreation}), ou à la première lecture si l'événement n'est pas encore traité. Le règlement et les
 * montants y sont figés ; les heures et les libellés de la course sont lus par
 * {@link sn.fidju.ride.RideQueries#findReceiptRide}, sans copie. Le passager lit le reçu de ses courses, l'opérateur et
 * le support tous les reçus.
 *
 * <p>L1-PAY-04, partie 2 : envoi du reçu par SMS ({@code POST /api/v1/rides/{rideId}/receipt/sms},
 * {@code sendRideReceiptSms}, {@code PaymentReceiptSmsService}, migration V71), et automatique au passage à
 * {@code PAYEE} d'une course saisie par l'opérateur. Ce module enregistre la demande et publie
 * {@link RideReceiptSmsRequested} ; le module {@code notification} lit {@link ReceiptQueries}, envoie, et implémente
 * {@link ReceiptSmsChannel}. Fermé tant que le texte du SMS et la limite des envois ne sont pas saisis.
 *
 * <p>L1-PAY-01, ADR 0063 (décision 18) : les lectures du motif d'écart hors de la vue de caisse ({@code getPayment},
 * {@code listRidePayments}, {@code lastPayment} de {@code listUnpaidRides}) par le gestionnaire de flotte ou
 * l'administrateur laissent une ligne dans {@code payment_discrepancy_read_traces} (migration V36,
 * {@code PaymentDiscrepancyReadTrace}) : une ligne par réponse {@code 200} qui rend au moins un motif non nul, dans la
 * transaction de la lecture, avec identifiants seuls (lecteur, heure, opération, paiements), jamais le motif ; échec
 * d'écriture : lecture en erreur serveur ; purge à 3 mois ({@code PaymentDiscrepancyReadTracePurge}).
 *
 * <p>Effacement à l'échéance des données d'un compte passager ({@code PaymentPassengerDataEraser}, SPI
 * {@link sn.fidju.account.PassengerDataEraser}, L1-ACC-03, migration V82) : paiements dont le passager est l'auteur
 * détachés, montants gardés ; réponses mémorisées du compte supprimées.
 *
 * <p>Dépend de l'API publique du module {@code account} (SPI {@link sn.fidju.account.PassengerDataEraser}), du module
 * Courses par son API publique ({@link sn.fidju.ride.RidePaymentUpdates},
 * {@link sn.fidju.ride.RideQueries}, {@link sn.fidju.ride.RideStatus}), du module Chauffeurs par la SPI qu'il implémente
 * ({@link sn.fidju.driver.ShiftCollections}) et par son API publique ({@link sn.fidju.driver.CashHandovers},
 * {@link sn.fidju.driver.ShiftQueries} ;
 * dépendance prévue par {@code evenements-modules.md}, section 2, sans
 * cycle : {@code driver} ne dépend pas de {@code payment}) et du paquet technique partagé
 * ({@link sn.fidju.shared.CallingTablet}, {@link sn.fidju.shared.IdGenerator}).
 */
@ApplicationModule(displayName = "Paiement", allowedDependencies = {"shared", "account", "ride", "driver"})
package sn.fidju.payment;

import org.springframework.modulith.ApplicationModule;
