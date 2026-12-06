---
name: saas-milestone
description: Implement or verify one authorized milestone of Project 4's Java multi-tenant SaaS with TDD and real PostgreSQL acceptance checks.
---

# SaaS Milestone

Read repository-root AGENTS.md and docs/technical-plan.md. Resolve these from the repository root, not this directory. This Skill does not approve the plan or authorize implementation during planning, setup or review.

## Scope

Confirm the exact authorized milestone, acceptance criteria and approved deviations from conversation evidence. M2.A–M2.F are internal steps, not additional milestones or merge gates. Inspect current code, tests, migrations and Git state when initialized. Preserve unrelated work.

Map criteria to modules, SQL objects, transaction boundaries, API contracts, frontend slice and test matrix. Follow the planned migration sequence. Do not scaffold future milestones or prebuild abstractions.

## Implementation

Follow the root TDD gate for every behavior and correction: record meaningful Red before application changes, minimal Green, then Refactor. If infrastructure prevents behavioral Red, fix authorized test setup first; never implement and reconstruct evidence later.

- M1: prove closed security, role separation, readiness failure, transaction context lifecycle and real frontend-to-Java smoke. Record bootstrap separately.
- M2: follow ordered increments. Sessions/CSRF precede public account flows. Run direct app_web SQL checks, commit-time ownership tests and both deterministic login/reset interleavings.
- M3: enforce tenant-composite relations, project access and expectedVersion in details, lists, aggregates and mutations. Verify revocation against in-flight work.
- M4: real API/database E2E, HTTPS cookies/CSRF, tenant-cache transitions and closed restoration drill. Report measured performance without inventing production capacity.

Use concrete services and framework contracts. Do not add interfaces just to make Mockito convenient. Keep secrets out of evidence.

## Verification and handoff

Discover actual commands from wrappers, manifests, scripts and CI. Run configured backend/frontend checks, applicable PostgreSQL/security/concurrency/migration/E2E tests and complete regression. Distinguish behavioral, test and environment failures. A required failed or skipped gate prevents a verified milestone.

Keep the matrix and Red/Green/Refactor evidence under docs/verification/ once implementation is authorized. Point each guarantee to its mechanism and behavioral test; justify not-applicable categories. Repeat full regression after corrections.

Route relevant reviews to specialist Skills. Independence requires a different authorized reviewer; Skill selection alone does not authorize agents. Stop after the requested milestone. Report actual Git/CI status; green tests never authorize merge or the next milestone.
