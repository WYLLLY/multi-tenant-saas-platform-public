# Effective permissions

| Operation | Owner | Admin | Member |
|---|---|---|---|
| Organization read | Own organization | Own organization | Own organization |
| Project details/lists/dashboard | All organization projects | All organization projects | Collaborator projects only |
| Create/edit/archive/restore project | Yes | Yes | No |
| Add/remove project collaborators | Yes | Yes | No |
| Create/edit/assign/archive/restore tasks | Visible active project | Visible active project | Collaborator active project |
| Receive an assignment | Must be collaborator | Must be collaborator | Must be collaborator |
| Read project collaborators | Visible project | Visible project | Collaborator project |
| Rename organization | Yes | Yes | No |
| Read organization people/invitations/audit | Yes | Yes | No |
| Invite Admin / change organization roles | Yes | No | No |
| Invite Member | Yes | Yes | No |
| Remove membership | Admin/Member | Member only | No |
| Transfer ownership | Yes, versioned | No | No |
| Leave organization | Transfer ownership first | Yes | Yes |

Only ADMIN/MEMBER are stored in memberships. Owner follows the single non-null organization pointer backed by the deferred owner FK. A user can own multiple organizations.

Archived projects and tasks remain readable. Project restore preserves individually archived tasks. An archived project blocks ordinary edits/additions/restores of children, but security removal still clears assignments and removes access. Revocation increments affected task versions, including archives, and cancels pending invitations that could recreate removed membership. Owner/Admin status alone never makes a user assignable.

These are server/database guarantees, not UI permissions. A foreign or inaccessible resource returns404; a forbidden operation on a visible resource returns403. URL IDs, cached roles and browser controls never authorize a request.
