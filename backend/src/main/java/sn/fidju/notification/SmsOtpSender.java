package sn.fidju.notification;

import org.springframework.stereotype.Component;
import sn.fidju.account.LoginCode;
import sn.fidju.account.OtpSendException;
import sn.fidju.account.OtpSender;
import sn.fidju.shared.Language;
import sn.fidju.shared.PhoneNumber;

/**
 * Implémentation par SMS de la SPI {@link OtpSender} du module Comptes : la politique d'envoi ({@link SmsSendPolicy})
 * puis la passerelle ({@link SmsGateway}). Le texte du SMS est composé par la passerelle ({@code LoginCodeSms}).
 *
 * <p>Un refus de la politique et une panne du fournisseur ({@link SmsDeliveryException}) deviennent la même
 * {@link OtpSendException}. Toute autre exception de la passerelle remonte telle quelle.
 */
@Component
class SmsOtpSender implements OtpSender {

    private final SmsGateway gateway;
    private final SmsSendPolicy policy;

    SmsOtpSender(SmsGateway gateway, SmsSendPolicy policy) {
        this.gateway = gateway;
        this.policy = policy;
    }

    @Override
    public void authorize(PhoneNumber recipient) {
        try {
            policy.authorize(recipient);
        } catch (SmsDeliveryException refused) {
            throw new OtpSendException(refused);
        }
    }

    @Override
    public void sendLoginCode(PhoneNumber recipient, LoginCode code, Language language) {
        try {
            gateway.sendLoginCode(recipient, code, language);
        } catch (SmsDeliveryException failure) {
            throw new OtpSendException(failure);
        }
    }
}
