# Prompt : ajouter ma partie à l'architecture diagram de ShareMate

Tu travailles sur le dépôt `ShareMate-Swent/sharemate` (app Android Kotlin, MVVM, Firebase).
Lis d'abord `AGENTS.md` et `CLAUDE.local.md` : ils s'appliquent à cette tâche.

## Objectif

Ajouter **mon travail** (GitHub : `EliDez17`) à l'architecture diagram du projet, sans casser ce que les autres y ont mis.
Le diagramme est un diagramme Excalidraw, lié depuis la section « Architecture Diagram » de `README.md`.

## Étape 1 : inventorier tout ce que j'ai fait (ne te fie pas à ma liste, vérifie)

1. Liste toutes mes PRs, ouvertes et fermées :
   `gh api -X GET search/issues -f q='repo:ShareMate-Swent/sharemate is:pr author:EliDez17' -f per_page=100 --paginate`
   (pagine avec `per_page=100&page=N`, n'utilise pas `gh pr`, il est refusé).
2. Pour chaque PR fusionnée (`merged_at` non nul), lis le titre, la description et les fichiers touchés :
   `gh api repos/ShareMate-Swent/sharemate/pulls/{n}` et `.../pulls/{n}/files`.
   Ignore les PRs fermées sans fusion, ou dis clairement qu'elles ne sont pas dans le diagramme.
3. Regroupe-les par composant d'architecture (couche UI, ViewModel, repository/model, Cloud Functions, règles Firestore/Storage, notifications, sync/offline, etc.). Pour chaque composant, donne :
   - les classes et fichiers réels (chemins du dépôt, vérifiés dans le code actuel de `main`) ;
   - les dépendances : quelle classe appelle quelle autre, quelles collections Firestore, quels services Firebase (Auth, Firestore, Storage, FCM, Functions) ;
   - les PRs qui l'ont créé ou modifié.
4. Vérifie que chaque classe citée existe encore sur `main`. Une classe supprimée ou renommée par une PR plus récente ne va pas dans le diagramme.

Point de départ à confirmer ou corriger (issu des titres de mes PRs, pas vérifié dans le code) :
- **Items / fridge** : statut et expiration, confidentialité stricte privé/partagé, `lastEditedBy` / `lastEditedAt`, création d'item en file d'attente hors ligne, écriture des seuls champs modifiés, dialogue d'édition.
- **Notifications** : pipeline de notifications et deep links, notifications d'expiration, préférences d'expiration par utilisateur, page de réglages, enregistrement push (FCM), canal de notifications du chat.
- **Household** : suppression d'un household privé à la sortie (Cloud Function callable + transaction côté serveur), comportement hors ligne (Create, Join et Leave désactivés, cache périmé ignoré).
- **Offline / sync** : politique offline/online (`docs/offline-online-policy.md`), bannière globale offline/syncing, écritures en attente sans listener, réessai idempotent des badges du frigo.
- **Profil et réglages** : page Edit profile (pseudo, photo), composants partagés (`AppSubPage`, boutons d'auth, `AppPrimaryButton`, bannière et colonne scrollable).
- **Règles Firestore** : validation des champs de statut et d'édition, limites de longueur des textes, mots de passe et quantités.
- **Divers** : mise à jour de CameraX (pages de 16 Ko), recettes classées par part d'ingrédients correspondants (PR #768 encore ouverte), refonte des écrans household.

## Étape 2 : trouver le diagramme actuel

- Le lien Excalidraw est dans `README.md`, section « Architecture Diagram ». Le texte du lien et son URL ont des identifiants différents : demande-moi lequel est le bon.
- Depuis une session cloud, `excalidraw.com` et `json.excalidraw.com` sont bloqués par le proxy. **N'essaie pas de contourner ça.**
  Si tu ne peux pas lire le diagramme, demande-moi un export `.excalidraw` (ou PNG/SVG) à déposer dans le dépôt, par exemple dans `docs/`.
- Une fois que tu as le diagramme, décris-moi en quelques lignes ce qui est déjà dessiné (couches, flèches, code couleur, nommage) pour que ma partie suive le même style.

## Étape 3 : proposer, puis attendre mon accord

Avant de modifier quoi que ce soit, présente-moi en mots simples :
- la liste des composants que tu veux ajouter ou compléter, et les flèches entre eux ;
- ce que tu laisses de côté et pourquoi ;
- le format que tu proposes (voir ci-dessous).
Je choisis. Ne code pas et n'édite pas le diagramme avant ma réponse.

Formats possibles, à me proposer selon ce que tu as pu lire :
1. Un fichier `.excalidraw` mis à jour que je réimporte sur excalidraw.com.
2. Un fragment Excalidraw ou Mermaid de ma partie seule, que je colle moi-même dans le diagramme commun.
3. Une description texte précise (composants, flèches, libellés), si le diagramme reste uniquement en ligne.

## Étape 4 : produire

- Reprends le style du diagramme existant (formes, couleurs, noms des couches).
- Utilise les vrais noms de classes, de collections et de Cloud Functions du code, pas des noms inventés.
- Pour chaque nœud ou flèche ajouté, garde une trace de la PR et du fichier qui le justifient.
  Je dois pouvoir expliquer chaque choix à l'oral.
- Si tu modifies `README.md` (nouveau lien, nouvelle section), garde le changement minimal.

## Règles de travail

- Branche à partir de `main` et vise `main`. Pousse uniquement sur ta propre branche.
- Ne crée pas de PR sans que je te le demande. Si je le demande, fais les formalités habituelles : `Closes #N`, assignee, reviewer, label, milestone. Mets ce que tu peux et liste le reste pour moi.
- Dans la description d'une éventuelle PR, indique quel agent a écrit quoi et laisse une liste « Verified by hand » vide pour moi.
- Pas de rapports de run ni de notes d'agent dans le dépôt.

## Livrable attendu

1. Le tableau « composant → classes/fichiers → PRs → dépendances », que je relis avant tout dessin.
2. Le diagramme (ou fragment) mis à jour, dans le format que j'aurai choisi.
3. La liste de ce qui n'a pas pu être vérifié (diagramme illisible, classes introuvables, PRs sans impact visible dans l'architecture).
