<#-- Changement du mot de passe initial (action requise UPDATE_PASSWORD) : le mot de passe remis au chauffeur est temporaire. -->
<#import "template.ftl" as layout>
<#import "commun.ftl" as fj>
<#-- Messages du gabarit : les informations (rappel du changement obligatoire) sont écartées, car la page porte déjà son explication ;
     les erreurs de champ (mots de passe différents, champ vide) s'affichent sous leur champ, une seule fois.
     Le refus de la politique de mot de passe (longueur, etc.) est une erreur globale de Keycloak, rattachée à aucun champ :
     le gabarit l'affiche, sinon le chauffeur ne verrait aucun refus. -->
<@layout.registrationLayout displayMessage=(message?has_content && message.type == 'error' && !messagesPerField.existsError('password', 'password-confirm')); section>
    <#if section = "header">
        ${msg("fjTitreMotDePasseInitial")}
    <#elseif section = "form">
        <p class="fj-explication">${msg("fjExplicationMotDePasseInitial")}</p>
        <form id="kc-passwd-update-form" class="fj-formulaire" action="${url.loginAction}" method="post" autocomplete="off">
            <div class="fj-groupe">
                <label for="password-new" class="fj-etiquette">${msg("fjNouveauMotDePasse")}</label>
                <@fj.champMotDePasse id="password-new" nom="password-new" erreur=messagesPerField.existsError('password') />
                <#if messagesPerField.existsError('password')>
                    <p id="input-error-password" class="fj-message fj-message-error" role="alert">
                        <span class="fj-ic fj-ic-info" aria-hidden="true"></span>
                        <span class="fj-message-texte">${kcSanitize(messagesPerField.get('password'))?no_esc}</span>
                    </p>
                </#if>
            </div>
            <div class="fj-groupe">
                <label for="password-confirm" class="fj-etiquette">${msg("fjConfirmerMotDePasse")}</label>
                <@fj.champMotDePasse id="password-confirm" nom="password-confirm" erreur=messagesPerField.existsError('password-confirm') />
                <#if messagesPerField.existsError('password-confirm')>
                    <p id="input-error-password-confirm" class="fj-message fj-message-error" role="alert">
                        <span class="fj-ic fj-ic-info" aria-hidden="true"></span>
                        <span class="fj-message-texte">${kcSanitize(messagesPerField.get('password-confirm'))?no_esc}</span>
                    </p>
                </#if>
            </div>
            <#-- Les autres sessions du compte sont fermées au changement du mot de passe. -->
            <input type="hidden" name="logout-sessions" value="on">
            <div class="fj-actions">
                <button type="submit" name="login" class="fj-bouton fj-bouton-primaire">${msg("fjEnregistrer")}</button>
            </div>
        </form>
    </#if>
</@layout.registrationLayout>
