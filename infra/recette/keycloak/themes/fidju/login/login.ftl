<#-- Connexion par matricule et mot de passe (chauffeur) ou identifiant et mot de passe (back-office).
     Reproduit la zone des champs de l'écran c_connexion du prototype (docs/design/prototype), en une colonne (ADR 0056).
     Un seul message d'échec, quelle que soit la cause : il ne dit ni lequel des deux champs est faux, ni si le compte existe. -->
<#import "template.ftl" as layout>
<#import "commun.ftl" as fj>
<@layout.registrationLayout displayMessage=(message?has_content && message.type != 'error'); section>
    <#if section = "header">
        <#if fj.estChauffeur()>${msg("fjTitreChauffeur")}<#else>${msg("fjTitreService")}</#if>
    <#elseif section = "form">
        <#assign chauffeur = fj.estChauffeur()>
        <#assign echec = messagesPerField.existsError('username','password') || (message?has_content && message.type == 'error')>
        <#if realm.password>
            <#-- data-fj-* : seuil d'essais (affichage seulement) et durée du blocage affiché, en secondes (voir js/fidju.js). -->
            <form id="kc-form-login" class="fj-formulaire" action="${url.loginAction}" method="post" autocomplete="off"
                  data-fj-echec="${echec?c}" data-fj-essais-max="5" data-fj-attente="180">
                <div class="fj-groupe">
                    <label for="username" class="fj-etiquette"><#if chauffeur>${msg("fjMatricule")}<#else>${msg("fjIdentifiant")}</#if></label>
                    <div class="fj-champ<#if echec> fj-champ-erreur</#if>">
                        <span class="fj-ic fj-ic-compte" aria-hidden="true"></span>
                        <input id="username" name="username" type="text" class="fj-entree" value="${(login.username!'')}"
                               autocomplete="off" autocapitalize="none" autocorrect="off" spellcheck="false" dir="ltr"
                               aria-invalid="${echec?c}"<#if echec> aria-describedby="fj-echec"</#if>>
                    </div>
                </div>
                <div class="fj-groupe">
                    <label for="password" class="fj-etiquette">${msg("fjMotDePasse")}</label>
                    <@fj.champMotDePasse id="password" nom="password" erreur=echec />
                </div>
                <#if echec>
                    <p id="fj-echec" class="fj-message fj-message-error" role="alert">
                        <span class="fj-ic fj-ic-info" aria-hidden="true"></span>
                        <span class="fj-message-texte"><#if chauffeur>${msg("fjEchecChauffeur")}<#else>${msg("fjEchecService")}</#if></span>
                    </p>
                </#if>
                <p id="fj-trop-essais" class="fj-message fj-message-error" role="alert" hidden>
                    <span class="fj-ic fj-ic-info" aria-hidden="true"></span>
                    <span class="fj-message-texte">${msg("fjTropEssais")}</span>
                </p>
                <div class="fj-actions">
                    <input type="hidden" id="id-hidden-input" name="credentialId" <#if auth.selectedCredential?has_content>value="${auth.selectedCredential}"</#if>>
                    <button type="submit" id="kc-login" name="login" class="fj-bouton fj-bouton-primaire">${msg("fjSeConnecter")}</button>
                </div>
            </form>
            <#if chauffeur>
                <p class="fj-aide">${msg("fjAideOubli")}</p>
            </#if>
        </#if>
    </#if>
</@layout.registrationLayout>
