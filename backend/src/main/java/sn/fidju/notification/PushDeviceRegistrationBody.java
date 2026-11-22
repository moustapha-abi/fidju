package sn.fidju.notification;

/**
 * Corps {@code PushDeviceRegistration} du contrat, tel que reçu, avant contrôle par {@link PushDeviceRules#order}.
 *
 * <p>Porte le jeton FCM, donnée personnelle : aucun {@code toString()} ne le montre.
 *
 * @param platform {@code ANDROID} ou {@code IOS}, obligatoire
 * @param app {@code PASSENGER} ou {@code DRIVER}, obligatoire
 * @param pushToken jeton FCM, obligatoire, 1 à 4096 caractères
 * @param appVersion version de l'app, facultative, 30 caractères au plus
 */
record PushDeviceRegistrationBody(String platform, String app, String pushToken, String appVersion) {

    @Override
    public String toString() {
        return "PushDeviceRegistrationBody[platform=" + platform + ", app=" + app + ", pushToken masqué, appVersion="
                + appVersion + "]";
    }
}
