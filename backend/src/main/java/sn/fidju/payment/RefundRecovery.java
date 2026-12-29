package sn.fidju.payment;

import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** Au démarrage du cœur, les demandes de remboursement restées sans réponse passent « à vérifier ». */
@Component
class RefundRecovery {

    private final RefundService refunds;

    RefundRecovery(RefundService refunds) {
        this.refunds = refunds;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onReady() {
        refunds.interruptUnanswered();
    }
}
