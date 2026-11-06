# Known issues

- Deployment-specific object storage, database failover, backup/restore and retention policies need host qualification.
- Docker must be running for the attachment transaction tests; enable both `mysqlJournalTests` and `postgresJournalTests` for the additional journal-provider cases. On Windows use `-Dexec.skip=true` for the inherited POSIX console-summary command.
- Redis presence needs `qbit-redis` on the classpath; it is an optional dependency.
- The matching Next UI and host configuration must be verified before rollout.
