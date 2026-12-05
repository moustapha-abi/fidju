<#-- Éléments communs aux pages du thème FIDJU. -->

<#-- Vrai pour la connexion d'un chauffeur : client d'un téléphone (fidju-tablette-<id>, ADR 0040). Les autres clients du royaume (back-office) ont la même présentation, avec le logo. -->
<#function estChauffeur>
    <#return client?? && (client.clientId)?? && client.clientId?starts_with("fidju-tablette-")>
</#function>

<#-- Champ de mot de passe avec bouton « Afficher » (ADR 0059) : masqué à chaque chargement, retour au masquage en 4 secondes, à la sortie du champ et à l'envoi, par js/fidju.js servi par Keycloak. -->
<#macro champMotDePasse id nom autocompletion="off" erreur=false>
    <div class="fj-champ<#if erreur> fj-champ-erreur</#if>">
        <span class="fj-ic fj-ic-cadenas" aria-hidden="true"></span>
        <input id="${id}" name="${nom}" type="password" class="fj-entree" autocomplete="${autocompletion}"
               autocapitalize="none" autocorrect="off" spellcheck="false"
               aria-invalid="${erreur?c}"<#if erreur> aria-describedby="fj-echec"</#if>>
        <button type="button" class="fj-afficher" data-fj-afficher aria-controls="${id}" aria-pressed="false"
                aria-label="${msg("fjAfficherAria")}"
                data-fj-libelle-afficher="${msg("fjAfficher")}" data-fj-libelle-masquer="${msg("fjMasquer")}"
                data-fj-aria-afficher="${msg("fjAfficherAria")}" data-fj-aria-masquer="${msg("fjMasquerAria")}">${msg("fjAfficher")}</button>
    </div>
</#macro>
