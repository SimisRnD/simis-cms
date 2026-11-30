---
id: oauth
title: OAuth Setup
# prettier-ignore
description: SimIS CMS can be configured for OAuth users, roles, and groups
---

SimIS CMS has built-in user logins and management. It can hand sign-in to an OpenID Connect provider instead, and the provider can also supply each person's roles and groups.

Roles map to the built-in portal roles, such as System Administrator, Content Manager, and Data Manager. Web pages, specific widgets, and data directories can be limited to specific roles.

Groups map to the customized portal groups which users can be assigned to. Web pages, specific widgets, and data directories can be limited to specific groups.

## Before you start

- **Set the site's address.** The address the provider sends people back to is built from the **Site URL** site setting: `<site URL>/oauth/callback`. If the Site URL is wrong, sign-in fails at the provider.
- **Check the provider's endpoint layout.** The endpoints are built from the service URL in the layout Keycloak uses: `<service URL>/protocol/openid-connect/auth`, `/token`, `/userinfo` and `/logout`.

## Set up the provider (Keycloak example)

In Keycloak:

1. Create a realm or use an existing one
2. Add a client: simis-cms
3. Add the site's callback as a valid redirect URI: `https://www.example.com/oauth/callback`
4. Add Client Roles to Keycloak: system-administrator, content-manager, content-editor, community-manager, data-manager, ecommerce-manager
5. Add Realm Groups to Keycloak: employees, supervisors, global-data-manager, etc.
6. Create Client Mappers and Tokens: User Client Role (roles), Group Membership (groups)
7. Create users and choose roles and groups for the user

## Configure SimIS CMS

Open **Admin**, then **Single Sign-On Settings** (`/admin/sso-properties`). Saving asks you to confirm your password or authenticator code, because these settings decide who can get in.

| Setting | Property | What to enter |
| --- | --- | --- |
| OpenAuth enabled | `oauth.enabled` | The switch. The other settings do nothing until it is on. Turning it off returns the site to password sign-in and keeps what is configured. |
| OpenAuth provider | `oauth.provider` | A name for the provider, such as `Keycloak` |
| OpenAuth client ID | `oauth.clientId` | The client you registered, such as `simis-cms` |
| OpenAuth client secret | `oauth.clientSecret` | The client's secret. It is stored encrypted and shows blank after saving; leave it blank to keep the current one. |
| OpenAuth service URL | `oauth.serviceUrl` | The realm's address, such as `https://sso.example.com/realms/example` |
| OpenAuth redirect guests | `oauth.redirectGuests` | When on, signed-out visitors go straight to the provider and never see this site's login page |
| OpenAuth role attribute | `oauth.role.attribute` | The claim that carries a person's roles. Defaults to `roles`. |
| OpenAuth group attribute | `oauth.group.attribute` | The claim that carries a person's groups. Defaults to `groups`. |

The two attribute settings are the ones most likely to be wrong. A mismatch does not fail loudly: sign-in succeeds and the account arrives with no roles or groups. If people can sign in but cannot see anything, check these first.

## Map roles and groups

Role and group mappings have no admin screen yet. Set them in the database.

Map each provider role to a portal role:

```sql
UPDATE lookup_role SET oauth_path = 'system-administrator' where code = 'admin';
UPDATE lookup_role SET oauth_path = 'content-manager' where code = 'content-manager';
UPDATE lookup_role SET oauth_path = 'content-editor' where code = 'content-editor';
UPDATE lookup_role SET oauth_path = 'community-manager' where code = 'community-manager';
UPDATE lookup_role SET oauth_path = 'data-manager' where code = 'data-manager';
UPDATE lookup_role SET oauth_path = 'ecommerce-manager' where code = 'ecommerce-manager';
```

Map each provider group to a portal group:

```sql
UPDATE groups SET oauth_path = '/learners' WHERE unique_id = 'learners';
UPDATE groups SET oauth_path = '/instructors' WHERE unique_id = 'instructors';
```

A role or group matches only when its `oauth_path` equals the value the provider sends, so a role or group with no `oauth_path` never matches. If the provider sends group identifiers instead of names, either configure it to send names or enter the identifiers here. Everyone who signs in this way is also placed in the All Users group.

After changing a mapping in the database, clear the cache on the **Cache Management** page (`/admin/cache-management`).
