package sn.fidju.ride;

import java.util.Objects;
import sn.fidju.shared.Language;
import sn.fidju.shared.PhoneNumber;

/**
 * Client qui appelle, saisi par l'opérateur pour une course d'origine {@code OPERATEUR} (schéma
 * {@code OperatorRideCreate} : {@code customerPhone}, {@code customerName}, {@code customerLanguage}).
 *
 * <p>Données personnelles : {@link #toString()} ne montre ni le numéro ni le nom.
 *
 * @param phone numéro du client, obligatoire
 * @param name nom du client, ou {@code null} ; au plus 100 caractères
 * @param language langue des SMS de la course, ou {@code null} si l'opérateur ne l'a pas indiquée
 */
record Customer(PhoneNumber phone, String name, Language language) {

    Customer {
        Objects.requireNonNull(phone, "phone");
    }

    @Override
    public String toString() {
        return "Customer[numéro et nom masqués, language=" + language + "]";
    }
}
