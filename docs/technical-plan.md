# Projet 4 — Multi-Tenant SaaS Platform

Version finale proposée — 30 octobre 2026.

Ce document définit le projet complet et remplace les propositions précédentes. Il ne constitue pas une autorisation d'implémentation. Aucun développement ne commence avant validation explicite ; chaque milestone conserve sa propre validation de sortie.

## 1. Objectif et périmètre

Construire un SaaS B2B professionnel permettant à plusieurs organisations de gérer leurs membres, projets et tâches, avec isolation stricte des organisations et permissions explicites.

Décisions retenues :

- Inscription libre avec vérification email.
- Un utilisateur peut appartenir à plusieurs organisations, avec un rôle différent dans chacune.
- Rôles effectifs : Owner, Admin, Member ; exactement un Owner par organisation.
- Owner/Admin accèdent à tous les projets de leur organisation ; Member uniquement aux projets dont il est collaborateur.
- Un Member collaborateur peut créer, modifier, affecter, archiver et restaurer les tâches du projet.
- Archivage et restauration des projets et tâches ; pas de suppression définitive en V1.
- Cinq écrans principaux connectés aux véritables API Java.
- Livraison prête à déployer en M4 ; hébergement distant non obligatoire.

Le backend Java reste prioritaire. Hors périmètre : facturation, abonnements, SSO, MFA, rôles personnalisés, pièces jointes, commentaires, notifications métier, temps réel, intégrations externes et application mobile. Aucun Kafka, Redis, microservice ou Kubernetes.

## 2. Architecture et stack

### 2.1 Stack

- Java 21, Spring Boot 4.1.x, Spring MVC, Spring Security, JPA/Hibernate, Maven Wrapper.
- PostgreSQL 18, Flyway, Spring Session JDBC.
- React, TypeScript strict, Vite, Tailwind CSS, React Router, TanStack Query.
- JUnit, Mockito, Testcontainers, Playwright ; Vitest et Testing Library pour les comportements frontend.
- Docker Compose, GitHub Actions, SMTP ; Mailpit en local et E2E.
- OpenAPI via une version compatible de Springdoc.

Les versions exactes et images sont figées en M1. Spring Security et Hibernate suivent le BOM Spring Boot. Pas de dépendances flottantes ou preview. Hibernate utilise exclusivement `ddl-auto=validate` ; Flyway possède l'évolution du schéma.

### 2.2 Monolithe modulaire pragmatique

Monorepo : `backend/`, `frontend/`, `docs/`.

| Module | Responsabilité |
|---|---|
| identity | Comptes, credentials, sessions, vérification et récupération |
| organizations | Organisations, memberships, invitations et propriété |
| projects | Projets et collaborateurs |
| tasks | Tâches, affectation et archivage |
| dashboard | Agrégations respectant les accès |
| audit | Historique métier et événements de sécurité |
| mail | Préparation, livraison et reprise des emails |
| platform | Configuration, contexte tenant, transactions, erreurs et observabilité |

Services applicatifs concrets avec injection par constructeur. Aucun couple systématique Service/ServiceImpl, port/adaptateur artificiel, repository générique, framework de commandes ou bus d'événements interne. Interfaces seulement pour les contrats de frameworks et les frontières réelles telles que SMTP. Les services publics permettent les appels entre modules ; leurs repositories restent internes. ArchUnit vérifie les cycles et les accès interdits.

Les contrôleurs utilisent des DTO, jamais les entités JPA. `Clock` standard est injectée. Un `TenantTransactionExecutor` concret centralise transaction et contexte ; il ne devient pas un framework métier.

### 2.3 Topologie

Navigateur HTTPS → reverse proxy et frontend statique → `/api/*` → Spring Boot → PostgreSQL et SMTP.

Frontend et API partagent la même origine. En développement, Vite relaie `/api` vers Java. Une instance du monolithe suffit. Compose contient PostgreSQL, Java et serveur web ; Mailpit est réservé au développement/test. L'ordonnanceur d'emails reste dans le monolithe, sans infrastructure événementielle supplémentaire.

## 3. Modèle de données et invariants

UUID générés serveur, instants UTC en `timestamptz`, échéances de tâches sous forme de dates. Emails normalisés par trim et minuscules, sans transformations spécifiques aux fournisseurs.

| Ensemble | Données essentielles |
|---|---|
| users | Email unique, nom affiché, hash, vérification, securityVersion, must_reset_password |
| Sessions Spring | Session HTTP et attributs techniques minimaux |
| auth_sessions | Utilisateur, version de sécurité, création, activité, expiration absolue, révocation |
| Tokens d'identité | Utilisateur, usage, hash, génération, état, expiration |
| organizations | Nom, owner_user_id, version, dates |
| memberships | organization_id, user_id, rôle de base |
| invitations | Organisation, email, rôle proposé, hash, génération, état, expiration |
| projects | Organisation, nom, description, archivage, version |
| project_members | Organisation, projet, utilisateur |
| tasks | Organisation, projet, titre, description, statut, priorité, échéance, responsable, archivage, version |
| audit_events | Organisation, acteur, action, cible, date, request ID, métadonnées sélectionnées |
| Email outbox | Référence métier, payload chiffré, état, tentatives, échéances, bail |
| Limitation | Compteurs atomiques par IP et identité pseudonymisée |

Toutes les tables métier tenant portent `organization_id NOT NULL`, sauf `organizations`, dont `id` est directement la clé tenant. Les FK composites incluent le tenant : tâche → projet, collaborateur → membership, responsable → collaborateur du même projet. Les clés cibles correspondantes sont uniques, immédiates et non partielles. Les responsables peuvent être nuls ; les autres composantes d'identité ne le peuvent pas. Les ressources ne changent pas d'organisation.

Les index couvrent les FK et principaux filtres avec le tenant en tête lorsque pertinent. Les enums, champs obligatoires et unicités métier sont contraints en base. Les noms de projets ne sont pas uniques.

### 3.1 Propriété structurelle

La seule source de propriété est `organizations.owner_user_id`.

| Élément | Contrainte exacte |
|---|---|
| organizations | `PRIMARY KEY (id) NOT DEFERRABLE` ; `owner_user_id NOT NULL` |
| memberships | `PRIMARY KEY (organization_id, user_id) NOT DEFERRABLE` |
| Membership → organisation | FK immédiate vers organizations(id), ON DELETE/UPDATE NO ACTION |
| Membership → utilisateur | FK immédiate vers users(id), ON DELETE/UPDATE NO ACTION |
| fk_org_owner | FK organizations(id, owner_user_id) → memberships(organization_id, user_id), DEFERRABLE INITIALLY DEFERRED, ON DELETE/UPDATE NO ACTION |

Seule la FK propriétaire est différée ; la clé référencée reste non différable et non partielle. Pas de RESTRICT sur cette FK différée, CASCADE, SET NULL, trigger de comptage des Owners, ou UNIQUE(owner_user_id). Un utilisateur peut posséder plusieurs organisations.

Les memberships stockent ADMIN ou MEMBER. Le rôle effectif OWNER est dérivé du pointeur. Création : organisation puis membership propriétaire dans la même transaction. JPA conserve le pointeur propriétaire scalaire, sans graphe circulaire imposé ; l'ordre de flush est explicite. Aucun succès HTTP avant commit.

Transfert : FOR UPDATE organisationnel → relecture propriétaire/memberships/version → autorisation de l'Owner courant → contrôle expectedVersion et cible → anciens/nouveaux propriétaires en rôle de base ADMIN → modification du pointeur et version → audit → commit. Cible identique refusée. Un Owner doit transférer avant de partir. Pas de suppression d'organisation en V1.

### 3.2 Permissions

| Action | Owner | Admin | Member |
|---|---|---|---|
| Tous les projets de l'organisation | Oui | Oui | Non |
| Projets dont il est collaborateur | Oui | Oui | Oui |
| Créer/modifier/archiver/restaurer un projet | Oui | Oui | Non |
| Gérer les collaborateurs | Oui | Oui | Non |
| Gérer les tâches d'un projet accessible | Oui | Oui | Oui |
| Lister membres et invitations | Oui | Oui | Non |
| Inviter/retirer un Member | Oui | Oui | Non |
| Nommer/rétrograder/retirer un Admin | Oui | Non | Non |
| Modifier le nom de l'organisation | Oui | Oui | Non |
| Transférer la propriété | Oui | Non | Non |
| Lire l'audit organisationnel | Oui | Oui | Non |
| Quitter | Après transfert | Oui | Oui |

Un Admin ne modifie ni son propre rôle ni celui d'un autre Admin. Un Member peut consulter les collaborateurs de ses projets pour l'affectation, sans annuaire global. Owner/Admin doivent eux aussi être collaborateurs pour être affectés à une tâche. Les invitations ne proposent jamais OWNER et ne changent jamais le rôle d'un membre déjà présent.

## 4. Isolation, grants et concurrence

### 4.1 Frontière tenant

Base et schéma partagés, filtrage applicatif explicite et RLS. Routes `/api/v1/organizations/{organizationId}` : le tenant fourni est non fiable.

Pour une opération ordinaire : authentification → transaction READ COMMITTED → contexte acteur/tenant via `set_config(..., true)` → précontrôle ciblé du membership → verrou organisationnel → relecture autoritative des droits → opération → DTO matérialisés → commit.

Le précontrôle refuse un non-membre sans verrouiller l'organisation ; il ne remplace pas la relecture après verrou. Le contexte et JPA/JDBC utilisent la même connexion transactionnelle. Aucun changement de tenant dans une transaction existante. Les paramètres `app.actor_user_id` et `app.organization_id` proviennent uniquement du serveur.

### 4.2 RLS

ENABLE et FORCE ROW LEVEL SECURITY sur les tables tenant. Policies pour app_web :

- SELECT : ligne de l'organisation courante, acteur présent.
- INSERT : WITH CHECK sur le tenant et présence d'un contexte acteur valide.
- UPDATE : USING et WITH CHECK sur le tenant et présence d'un contexte acteur valide.
- DELETE : USING sur le tenant et présence d'un contexte acteur valide, seulement sur les tables autorisées, notamment memberships et collaborateurs.
- Pas de DELETE runtime sur organisations, projets, tâches ou audit.
- Contexte absent/vide : aucun accès ordinaire ; malformé : échec fermé.

Les permissions projet et le RBAC sont contrôlés dans Java et les requêtes. RLS protège le tenant, pas contre une compromission complète du backend capable de choisir le contexte SQL. Les contrôles FK peuvent contourner le filtrage RLS ; aucune erreur SQL brute n'est exposée.

Exceptions bornées :

1. Découverte sans tenant, acteur authentifié : SELECT de ses seuls memberships et organisations associées. Pas d'exception d'écriture ou de verrouillage. Les policies memberships ne consultent pas organizations, évitant une récursion.
2. Création : UUID serveur, contexte du nouvel UUID, organisation et propriétaire atomiques pour un compte vérifié.
3. Invitation : compte connecté et email vérifié ; prévalidation ciblée hash/email/état/expiration avant verrou organisationnel exclusif, puis revalidation intégrale sous verrou avant consommation. Un token invalide ne verrouille pas une organisation.

### 4.3 Compatibilité des verrous

SELECT FOR SHARE et FOR UPDATE nécessitent SELECT sur les colonnes lues et UPDATE sur au moins une colonne de la table verrouillée. Les policies SELECT et UPDATE USING s'appliquent ensemble. Par conséquent, la policy UPDATE organisationnelle reste tenant-scoped et n'est pas réservée aux seuls administrateurs : les Members doivent pouvoir acquérir SHARE.

Grants organizations pour app_web : SELECT, INSERT des colonnes nécessaires, UPDATE(name, owner_user_id, version, updated_at). Pas d'UPDATE(id, created_at), DELETE, DDL ou TRUNCATE. Le droit SQL de verrouiller ne confère aucun droit métier : un Member reste interdit de modification administrative par Java.

Verrou via SELECT dédié sans jointure, `FOR SHARE OF o` ou `FOR UPDATE OF o`. Pas de verrou pessimiste générique sur les jointures, audit append-only ou tables de liaison sans UPDATE. Pas de grant artificiel pour contourner ces restrictions.

Transactions tenant READ WRITE même pour les GET verrouillés ; pas de `@Transactional(readOnly=true)` sur ces chemins. Champs JPA immuables explicitement `updatable=false` ; tests des UPDATE Hibernate réels sous grants restreints.

### 4.4 Rôles et JPA

- app_web : aucun SUPERUSER, BYPASSRLS, propriété de table ou héritage de rôle privilégié.
- app_mailer : accès limité à l'outbox ; aucun accès métier.
- Migration : rôle distinct, absent des credentials runtime web.

Identité, sessions, compteurs et emails sont des tables techniques globales, non parcourables par API générique. Le web dépose/annule les emails et consulte leur statut dans un parcours autorisé.

OSIV, cache Hibernate de second niveau et query cache désactivés. EntityManager limité à une transaction/tenant. Repositories exigeant le tenant, et visibilité projet pour les Members, également dans listes, projections, recherches et agrégats.

### 4.5 Concurrence métier

FOR SHARE organisationnel pour les opérations ordinaires, dont mutations de tâches. FOR UPDATE dès l'entrée pour propriété, rôles, memberships, collaborateurs, métadonnées organisationnelles et cycle de vie des projets. Aucun upgrade tardif SHARE → UPDATE.

Ordre organisation → projet → ressources dépendantes, UUID stables pour les lots. Transactions courtes sans réseau. Droits relus après attente. Une opération autorisée avant révocation peut terminer ; après commit de révocation aucune nouvelle opération ne peut utiliser les anciens droits. Les réponses en transit ne sont pas rappelables.

Versions optimistes projets/tâches, expectedVersion requis, conflit 409. Retrait de membre/collaborateur : désaffectation, incrément des versions, suppression des accès et audit dans une transaction.

## 5. Identité et sécurité des sessions

### 5.1 Sessions

Spring Session JDBC pour la session HTTP ; registre auth_sessions indépendant pour l'autorisation, lié userId/principal/securityVersion. Chaque login crée un registre neuf ; jamais de réemploi d'un ancien registre HTTP.

Chaque requête vérifie liaison, révocation, version et expirations ; activité actualisée atomiquement seulement si valide. PostgreSQL indisponible : accès fermé. Inactivité 30 minutes, durée absolue 12 heures.

Logout révoque durablement le registre avant invalidation HTTP et suppression du cookie. Une sauvegarde tardive ne réactive pas l'autorisation. Logout-all et reset incrémentent securityVersion ; supprimer physiquement les sessions est un nettoyage, pas la garantie de révocation.

### 5.2 Login concurrent avec reset — protocole obligatoire

La vérification des credentials et la création de l'autorisation forment une seule décision, validée contre les changements de sécurité concurrents.

1. Lire un instantané userId, passwordHash, securityVersion et indicateurs de sécurité.
2. Vérifier Argon2id contre ce hash précis hors verrou, pour ne pas bloquer le compte pendant le calcul.
3. Ouvrir une transaction et acquérir FOR UPDATE sur users.
4. Relire l'état courant directement depuis PostgreSQL : pas de réutilisation d'une entité du premier niveau JPA ou d'un cache périmé.
5. Exiger le même hash, la même version, un compte vérifié et autorisé, et must_reset_password=false.
6. Si différent : 401 générique, aucun registre, aucun retry automatique utilisant la nouvelle version.
7. Sinon créer un auth_sessions neuf lié à la version effectivement vérifiée, dans cette même transaction.
8. Après commit seulement, finaliser rotation HTTP et persistance du SecurityContext. Tout échec empêche une réponse d'authentification réussie et nettoie la session partielle.

Il est interdit de vérifier l'ancien hash puis de relire la nouvelle version pour émettre une session à cette nouvelle version.

Le reset prend le même verrou users FOR UPDATE, revalide et consomme le token, remplace le hash, incrémente securityVersion, traite must_reset_password et invalide les tokens/emails concernés atomiquement. Logout-all et les autres changements de securityVersion utilisent également ce verrou.

Ordre identité : utilisateur → token ou registre → email. La validation de session prend les verrous dans cet ordre si plusieurs lignes doivent être verrouillées. Les transactions d'identité sont terminées avant les transactions tenant ; aucun chemin ne conserve un verrou organisationnel puis attend le verrou utilisateur de sécurité.

Si le reset commit avant la revalidation du login, le login échoue. Si le login commit en premier, son registre garde l'ancienne version et devient invalide au commit du reset. Même une réponse/cookie login arrivant après le reset ne donne alors aucun accès protégé. Une requête déjà autorisée avant le reset peut terminer.

### 5.3 Cookies, login HTTP et CSRF

Cookie production `__Host-SESSION`, Secure, HttpOnly, SameSite=Lax, Path=/, aucun Domain. Session uniquement par cookie : URL rewriting, paramètres et localStorage interdits. Cookie différent en développement HTTP ; profil production incompatible avec la configuration non sécurisée.

Filtre standard Spring Security : login en application/x-www-form-urlencoded, réponse JSON, rotation et persistance du SecurityContext. Le protocole verrouillé ci-dessus s'intègre avant la publication de l'authentification réussie ; la réussite de PasswordEncoder seule ne suffit jamais. Autres endpoints JSON.

CSRF sur toutes les méthodes mutantes, y compris login, inscription, récupération, logout et invitations. Token synchronisé côté session, exposé par GET /api/v1/auth/csrf, conservé en mémoire SPA et envoyé via X-CSRF-TOKEN. Renouvellement après login/logout/remplacement de session, cohérence token masqué/handler Spring. Réponse non cachée, erreur 403 sans replay automatique.

CORS fermé aux origines étrangères. Origin présent sur une mutation doit correspondre à l'origine configurée. Headers proxy acceptés uniquement depuis le proxy de confiance. SameSite est complémentaire à CSRF.

### 5.4 Passwords, tokens et limitation

Argon2id versionné : paramètres initiaux 19 MiB, 2 itérations, parallélisme 1, coût mesuré avant livraison. Mots de passe 12–128 caractères. Une inscription répétée ne remplace jamais un mot de passe existant. Aucun secret dans réponses/logs.

Tokens aléatoires 256 bits, hashes SHA-256 pour validation : vérification 24 h, reset 30 min, invitation 72 h. Usage unique et consommation atomique. Liens construits depuis origine configurée, jamais Host ; token dans fragment frontend, retiré de l'adresse puis transmis dans un body non journalisé.

Tokens d'identité : émission/rotation/consommation sous verrou utilisateur, revalidation après verrou ; unicité immédiate partielle (user_id, purpose) pour state=PENDING, clôture des expirés avant remplacement. Prélookup de hash autorisé pour retrouver userId, sans autoriser l'action. Invitations : verrou organisationnel et unicité immédiate des invitations PENDING par organisation/email ; expiration clôturée avant remplacement.

Limitation PostgreSQL atomique : login 5/min/email et 30/min/IP ; inscription, récupération, renvoi 5/h/email et 20/h/IP. Clés email HMAC, réponses publiques génériques. must_reset_password bloque le login jusqu'à reset réussi ; comptes non vérifiés vérifiés d'abord.

## 6. Reprise des emails

Création du token/invitation et de l'email dans la même transaction. Échec préparation/chiffrement : rollback intégral. Payload AES-GCM, nonce unique, identifiant de clé ; clé externe à PostgreSQL, Git et images. Seule copie récupérable du token : payload temporairement chiffré ; validation métier par hash.

Worker : réserve par FOR UPDATE SKIP LOCKED, bail 2 minutes, commit ; SMTP hors transaction avec timeouts ; finalisation conditionnée par identifiant de tentative courant ; reprise des baux expirés après crash.

États PENDING, PROCESSING, SENT, FAILED, CANCELLED, EXPIRED. Six tentatives maximum : immédiate puis délais 1 min, 5 min, 15 min, 1 h, 6 h. Jamais de nouvel envoi après expiration ; refus permanent FAILED. SENT signifie accepté par SMTP, pas reçu ou lu.

Renvoi manuel limité : invalider ancienne génération, annuler envois anciens et créer nouveau token/email atomiquement. Ancien email en transit possible mais token inutilisable. Crash après acceptation SMTP : doublon possible, jamais de garantie exactly-once ; token toujours à usage unique.

Payload effacé aux états terminaux, métadonnées purgées après 7 jours. Clés sauvegardées séparément et rotation documentée ; clé manquante ne déclenche jamais d'envoi en clair. Le mailer ne parcourt pas les tables tenant.

## 7. Métier et API

Projet : nom, description texte, collaborateurs, archivage/version. Tâche : titre, texte, TODO/IN_PROGRESS/DONE, LOW/MEDIUM/HIGH, échéance et responsable facultatifs. Toutes transitions de statut autorisées.

Projet archivé consultable mais non modifiable avec ses tâches/collaborateurs, sauf nettoyage de sécurité. Restaurer un projet ne restaure pas les tâches archivées individuellement.

Dashboard : projets actifs accessibles, tâches actives par statut, tâches affectées à l'utilisateur, tâches non terminées avec échéance avant la date UTC courante. Archives exclues ; aucun compteur de projet inaccessible.

Audit métier dans la transaction de mutation, append-only pour l'application, métadonnées sélectionnées sans corps/secrets. Événements d'identité et refus distincts. Pas de promesse d'infalsifiabilité face au DBA.

### 7.1 Contrat REST

Préfixe /api/v1 ; noms/titres ≤200 caractères, descriptions ≤10000. Pagination 25 par défaut/100 maximum ; tri allowlist avec UUID de départage. expectedVersion requis pour mutations versionnées, archivage et transfert. Créations 201 + Location ; demandes publiques d'email 202 générique.

Erreurs application/problem+json, code stable, request ID et erreurs de champs : 400 contrat, 401 session/credentials, 403 action interdite sur ressource visible, 404 inexistante/inaccessible, 409 conflit, 429 limitation, 503 indisponibilité/timeout de verrou. Aucun SQL/stack trace/nom de contrainte. Pas de retry automatique de POST après résultat réseau ambigu.

### 7.2 Endpoints

- GET /auth/csrf, /me ; POST /auth/register, /verify-email, /resend-verification, /login, /logout, /logout-all, /forgot-password, /reset-password.
- POST /organizations ; GET /me/organizations ; GET/PATCH /organizations/{orgId}.
- Sous /organizations/{orgId} : GET /members ; PATCH/DELETE /members/{userId} ; POST /leave, /ownership-transfer.
- GET/POST /invitations ; POST /invitations/{invitationId}/resend ; DELETE /invitations/{invitationId} (révocation) ; POST /invitations/accept ; GET /audit-events.
- GET/POST /projects ; GET/PATCH /projects/{projectId} ; POST /projects/{projectId}/archive et /restore.
- GET /projects/{projectId}/collaborators ; PUT/DELETE /projects/{projectId}/collaborators/{userId}.
- GET/POST /projects/{projectId}/tasks ; GET/PATCH /projects/{projectId}/tasks/{taskId} ; POST /projects/{projectId}/tasks/{taskId}/archive et /restore.
- GET /dashboard.

## 8. Milestones

### M1 — Foundation & Infrastructure

Livrables : structure modulaire, Maven, sécurité fermée par défaut, validation/erreurs/logs, exécuteur tenant, JPA, Dockerfiles/Compose, PostgreSQL/Mailpit, frontend Vite/Tailwind/navigation et appel réel Java, OpenAPI local, CI et README.

Migration V001 : schémas/grants ; provisionnement des rôles séparé. Liveness sans dépendance DB ; readiness vérifie base, schéma et privilèges indispensables.

Tests TDD : fermeture des routes, disponibilité, erreurs ; Testcontainers migrations/grants/contexte transactionnel ; ArchUnit ; smoke Playwright ; démarrage depuis base vide. Bootstrap minimal d'exécution des tests identifié, jamais assimilé à un faux Red métier.

Acceptation : builds reproductibles, runtime sans DDL, routes fermées, readiness négative en panne DB, CI verte et preuves TDD.

### M2 — Identity, Authentication & Organizations

Un seul milestone avec six incréments internes ; chaque incrément suit TDD, mais ne constitue pas un milestone ou merge autonome.

| Incrément | Livrables | Migrations | Validation interne |
|---|---|---|---|
| M2.A | Identité de base, sessions, cookies, CSRF, limitation, login/logout, protocole verrouillé | V002 identité/tokens/compteurs ; V003 sessions | Fixtures de comptes vérifiés ; fixation, principal, expirations, révocation, CSRF, login/changement de sécurité concurrent |
| M2.B | Outbox, inscription/vérification, récupération et renvoi | V004 emails | Reprise crash/SMTP, tokens sérialisés, test exact login/reset avec vrai token/service |
| M2.C | Organisations, propriété, memberships, découverte, RLS, audit | V005 organisations/memberships/audit | Création atomique ; tests SQL grants/RLS/verrous sous app_web |
| M2.D | RBAC, départ/retrait, rôles, transfert | Aucune obligatoire | Permissions et courses transfert/retrait/départ |
| M2.E | Invitations et état de livraison | V006 invitations | Prévalidation, consommation unique, reprise et absence d'élévation |
| M2.F | Onboarding frontend et sélecteur d'organisation | Aucune obligatoire | Parcours E2E et régression complète M2 |

Pas de fixture dans migrations de production. Les endpoints de compte sont exposés derrière les protections M2.A.

Tests : registre neuf A→B, principal incohérent, échec création session, sauvegarde tardive après logout, login/reset, logout-all, renouvellement CSRF, renvoi/renvoi et renvoi/consommation, reset/reset, FK propriétaire au commit, transferts concurrents, acceptation/révocation/renvoi, invitation à membre existant sans changement de rôle, SMTP/crash/bail/doublons, E2E compte→organisation→invitation.

Acceptation : toutes garanties identité/propriété/RLS/reprise démontrées sur PostgreSQL réel ; pas d'organisation sans propriétaire, de double consommation ou de session obtenue après reset avec anciens credentials. Rien n'est reporté à M4 pour compenser une sécurité M2 incomplète.

### M3 — Multi-Tenant Core, Projects & Tasks

Livrables : projets/collaborateurs, tâches/affectation, archivage/restauration, filtres/pagination, dashboard, versions et audit. Frontend vertical réel : projets, espace projet et édition tâche.

V007 projets/collaborateurs ; V008 tâches/affectations : FK composites, contraintes, versions, RLS, index.

Tests TDD : IDs B dans endpoints A, mauvais parent de tâche, projet privé même tenant, affectation hors projet/tenant, listes/compteurs/recherches sans fuite, UPDATE Hibernate sous grants, deux éditions même version, mutation/retrait/archivage, nettoyage atomique et pool taille 1. E2E multi-organisations/rôles.

Acceptation : aucune relation inter-tenant, fuite de compteur, écrasement silencieux ou affectation résiduelle. Frontière de révocation démontrée par concurrence déterministe. API métier complète documentée.

### M4 — Frontend, Security Hardening & Production Readiness

Cinq écrans : accès/onboarding ; dashboard ; projets ; espace projet avec panneau tâche ; organisation avec membres/invitations/paramètres/audit selon rôle.

Interface en anglais, sombre/minimale, typographie système, accent unique, sidebar desktop/mobile compacte, micro-interactions courtes, reduced-motion, focus/clavier/contrastes. Aucun drag-and-drop, éditeur riche ou graphique fictif. États chargement/vide/erreur/conflit/session expirée/email en attente ou échec.

API réelles uniquement. Cache indexé par utilisateur/tenant/filtres, vidé aux transitions d'identité ; changement de tenant annule requêtes précédentes et rejette affichage de résultats tardifs.

Hardening : CSP, HSTS HTTPS, anti-framing, nosniff, referrer policy, no-store pour identité/réponses authentifiées, limites body/pagination/timeouts/proxy, images non-root, secrets externes. Logs JSON sans secrets ; métriques latence/erreurs/pool/conflits/outbox sans IDs à forte cardinalité. Actuator interne, OpenAPI statique livré. Compose production et étape migration dédiée.

Pas de migration fonctionnelle par défaut ; index/correctif supplémentaire seulement sur preuve mesurée.

Tests TDD : Playwright stack réel, cookies/CSRF HTTPS, clavier/mobile, changement tenant avec réponse retardée, révocation, texte hostile, pannes/reprise, migration M3, restauration sécurisée, mesures sur 10 organisations/100 projets/10000 tâches sans capacité de production inventée.

Acceptation : cinq écrans connectés, protections de livraison démontrées, backup restaurable en sécurité, reprise emails, aucun finding critique/élevé confirmé ouvert. Résultat prêt à déployer, sans prétendre à un staging distant inexistant.

## 9. Matrices de validation obligatoires

### 9.1 Rôle SQL réel et verrous

Connexions directes app_web, session_user=current_user=app_web ; pas de superuser suivi de SET ROLE pour les assertions. Fixtures administratives séparées sur DB jetable, tables détenues par un autre rôle. Catalogue vérifié : grants par colonne, RLS active/forcée, policies exactes, aucun héritage privilégié.

| Cas | Attendu |
|---|---|
| SELECT autorisé mais UPDATE retiré | FOR SHARE/FOR UPDATE : 42501 |
| UPDATE grant présent, policy UPDATE fausse/absente | SELECT simple possible, verrouillage sans ligne |
| Member contexte A sur organisation A | SHARE possible ; mutation administrative HTTP refusée |
| Contexte A visant B | Aucune ligne ni verrou B |
| Découverte sans tenant | SELECT propre possible, aucun verrou via exception |
| Contexte absent/vide hors découverte | Aucun accès métier |
| Contexte malformé | Échec fermé |
| Transaction READ ONLY | Verrou table persistante refusé, 25006 |
| FOR SHARE sur audit sans UPDATE | 42501 |
| SHARE/SHARE | Coexistence |
| SHARE/UPDATE ou UPDATE/SHARE | Attente observable ; NOWAIT 55P03 |
| Commit/rollback | Libération du verrou |
| Pool 1 : A → B → contexte absent | Aucun contexte résiduel |
| UPDATE colonne immuable | Refus grant |
| UPDATE Hibernate champ permis | Réussite sans écriture immuable |

Pour chaque table/commande tenant : accès propre, lecture/mutation étrangère refusée, INSERT B sous A refusé, déplacement tenant refusé ; couvrir projections, jointures, agrégats, SQL natif et bulk. Les modifications de grants/policies des tests négatifs sont isolées aux fixtures.

### 9.2 Propriétaire

Organisation+membership commit réussi ; organisation orpheline 23503 au commit ; SET CONSTRAINTS fk_org_owner IMMEDIATE avant membership 23503, après insertion réussite ; owner nul 23502 ; membership dupliqué 23505 ; propriétaire seulement membre d'une autre organisation 23503 ; suppression propriétaire sans transfert 23503 ; même user propriétaire de deux organisations autorisé.

Tester rollback transfert, transfert/transfert, transfert/retrait cible et transfert/départ. Observer commit réel : flush seul ne valide pas une FK différée.

### 9.3 Login/reset : entrelacement exact

Scénario principal :

1. Compte avec mot de passe P0, version v.
2. Login P0 : validation Argon2id réussie.
3. Barrière suspend le login immédiatement après cette validation, avant verrou utilisateur.
4. Autre connexion : vrai reset vers P1 avec token valide ; attendre son commit et vérifier version v+1/hash remplacé.
5. Reprendre le login ; il acquiert le verrou et relit l'état frais.
6. Attendre 401, aucun auth_sessions créé par cette tentative, aucun SecurityContext utilisable, aucun accès protégé avec les cookies reçus. Nouveau login P0 refusé, P1 accepté.

Scénario inverse : suspendre le login après insertion du registre sous verrou, démarrer reset et observer le blocage réel ; commit login puis reset ; vérifier registre à v devenu invalide après v+1. Retarder aussi la réponse HTTP login pour démontrer qu'un cookie arrivant après reset n'autorise rien.

Cas rollback : reset annulé, hash/version conservés ; login peut réussir seulement si toutes conditions initiales restent valides.

Connexions distinctes sous app_web, barrières et observation des verrous ; aucun sleep comme preuve. Le test doit échouer comportementalement avant correction sur un flux qui associe l'ancien hash vérifié à la nouvelle version. Il doit passer avec le protocole verrouillé sans affaiblissement d'assertions.

## 10. TDD, CI/CD et workflow Git

TDD obligatoire M1–M4 et tous les incréments : test avant comportement, Red exécuté/conservé, Green minimal, Refactor, tests pertinents puis régression complète. Cela inclut frontend, sécurité, reprise et exploitation.

Une erreur de compilation/Docker/connexion n'est pas un Red métier. Ne jamais reconstruire une preuve rétroactive ni supprimer/affaiblir des tests pour PASS. Rapports PASS/FAIL/SKIPPED avec nombres de réussites, échecs, erreurs et ignorés. Contrôle requis ignoré = milestone non validé.

Unitaires : règles/permissions/temps. Mockito : frontières externes, pas garanties SQL. Testcontainers : migrations, RLS, contraintes, sessions, transactions. Concurrence : connexions distinctes, barrières, pg_blocking_pids/timeouts. E2E : navigateur→Java→PostgreSQL/Mailpit, sans remplacement des API pour les critères d'acceptation.

CI PR : compilation/style sans réécriture/unitaires/ArchUnit ; PostgreSQL intégration/sécurité/concurrence/migrations ; lint/TypeScript/tests/build frontend ; OpenAPI/types synchronisés ; Playwright ; secrets/dépendances/images ; conservation rapports et traces d'échec. Couverture utile mais ne remplaçant pas les scénarios de garanties.

main protégée ; branches feature/m1-foundation, feature/m2-identity-organizations, feature/m3-projects-tasks, feature/m4-production-readiness ; commits atomiques Conventional Commits et staging ciblé. Une PR par milestone avec comportement, migrations, preuves TDD, résultats et limites. Review indépendante, CI verte, findings bloquants corrigés. Approbation explicite de chaque merge et du milestone suivant.

Workflow manuel de release après merge autorisé : images par commit/digest, migrations par étape dédiée. Rollback du code uniquement si schéma compatible ; sinon correction en avant ou restauration contrôlée.

## 11. Exploitation, restauration et limites

Runbooks : démarrage, migrations, disponibilité, incidents sessions, SMTP/outbox, clés, sauvegarde/restauration et rollback. README, modèle relationnel, matrice RBAC, OpenAPI, décisions d'architecture, modèle de menace et rapports de validation livrés.

Restauration en quarantaine globale : proxy fermé, application et mailer arrêtés. Avant réouverture : invalider toutes sessions restaurées, invalider tokens pendants, annuler emails restaurés et effacer payloads, forcer must_reset_password, réconcilier propriété/ACL depuis snapshot avec preuves externes et validation de l'opérateur autorisé, vérifier intégrité puis autoriser réouverture.

Reset obligatoire réutilise le parcours existant : nouveau hash, effacement flag et incrément version atomiques. Pour un compte non vérifié, nouvelle vérification préalable. Sans données suffisantes pour réconcilier les accès, toute l'application reste fermée. La limite de perte post-backup est documentée ; aucune reconstruction de sécurité n'est inventée.

Test M4 : backup → changement password/révocation/transfert → restore ; ancien password, anciennes sessions et anciens tokens ne réactivent aucun accès. Nouveau reset utilisable après réconciliation.

Risques assumés : RLS dépend d'un contexte serveur fiable ; accès intra-tenant contrôlé par Java ; contention possible du verrou organisationnel mesurée ; SMTP peut dupliquer un message ; perte de clé peut rendre des emails irrécupérables ; audit non inviolable face au DBA ; restauration conditionnée à des preuves d'accès suffisantes. Pas de garantie contre compromission complète serveur/DB/credentials privilégiés.

Effacement définitif comptes/organisations et rétention réglementaire hors V1. Archives métier/audit conservés, données techniques temporaires nettoyées.

## 12. Complétude et review

Le plan couvre architecture, modèle, API, RBAC, isolation/RLS, sessions/CSRF, concurrence, propriété, reprise emails, cinq écrans, migrations, quatre milestones, TDD, CI/CD, Git, observabilité et restauration.

La contre-review indépendante du fichier complet, réalisée le 30 octobre 2026, conclut **APPROVE — validation documentaire uniquement**, sans finding bloquant supplémentaire. Elle confirme le protocole login/reset (§5.2), les tests déterministes des deux ordres concurrents et du rollback (§9.3), ainsi que la conservation des quatre milestones et des garanties précédentes.

Les corrections sur tokens concurrents, restauration, liaison session/principal, grants/verrous, FK propriétaire, incréments M2 et simplicité Java sont conservées. Les deux clarifications rédactionnelles signalées lors de la contre-review sont intégrées : `organizations.id` constitue la clé tenant de cette table ; toutes les policies DML tenant exigent explicitement un contexte acteur valide.

Aucun test applicatif ou SQL n'est déclaré exécuté à ce stade. L'approbation documentaire n'est ni une validation d'implémentation ni une autorisation de développement.

## Références techniques

- PostgreSQL 18, droits SELECT et verrous : https://www.postgresql.org/docs/18/sql-select.html
- PostgreSQL 18, combinaison des policies : https://www.postgresql.org/docs/18/sql-createpolicy.html
- PostgreSQL 18, contraintes et références différées : https://www.postgresql.org/docs/18/sql-createtable.html
- PostgreSQL 18, conflits de verrous : https://www.postgresql.org/docs/18/explicit-locking.html
- Spring Security, sessions : https://docs.spring.io/spring-security/reference/servlet/authentication/session-management.html
- Spring Security, CSRF : https://docs.spring.io/spring-security/reference/servlet/exploits/csrf.html
