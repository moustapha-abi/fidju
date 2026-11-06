/** Feuille de style lue comme texte dans un test (`import … with { loader: 'text' }`). */
declare module '*.css' {
  const content: string;
  export default content;
}

/** Script Python lu comme texte dans un test (`map-view.spec.ts` : emprise du fond de carte). */
declare module '*.py' {
  const content: string;
  export default content;
}
