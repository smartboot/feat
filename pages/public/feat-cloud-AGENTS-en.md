# AGENTS.md — Feat Cloud application

These are rules for application projects, not contributors to the framework repository.

## Official knowledge and versions

- Index: https://smartboot.tech/feat/en/llms.txt
- Full docs: https://smartboot.tech/feat/en/llms-full.txt
- Quick start: https://smartboot.tech/feat/en/cloud/
- First business application: https://smartboot.tech/feat/en/building/first-business-application/
- AI development: https://smartboot.tech/feat/en/building/ai-coding-guide/

Read this file, README, POM, configuration, existing code and relevant docs before editing. Confirm JDK, Maven, Feat version and dependency scopes. Use consistent published artifacts; do not assume snapshot APIs are released. Check the version's source when documentation is insufficient; report uncertainty instead of inventing APIs.

Core and AI use Apache 2.0. Enterprise use of Cloud requires a Feat Cloud License through sponsorship. Never bypass licensing. Keep secrets outside source.

## Application rules

- Use @Controller, method-level @RequestMapping with RequestMethod when required, @PathParam for path variables and Cloud @Param for query, form and JSON fields. Path parameters support String, int/Integer, long/Long; invalid numeric conversion can yield zero. Mapper @Param is MyBatis's separate annotation.
- Use @Bean, field @Autowired with a matching setter, and field names matching bean names. Do not assume type-based injection or Spring annotations.
- Use feat.yml (preferred over feat.yaml) and profile overlays; @Value("${app.name}") with a matching setter, not @Value("app.name").
- Method interceptors are @Bean implementations of tech.smartboot.feat.cloud.interceptor.MethodInterceptor with intercept(InvocationContext). Bind using @Interceptors or @InterceptorBinding. They are singletons, so keep request state out of fields. Classes must be top-level, intercepted beans non-final, and members declared on the bean itself; self-invocation enters the chain. Recompile after changes.
- Use tech.smartboot.feat.router.Context for request and response; do not introduce Servlet or Spring MVC types. Use setHttpStatus(HttpStatus.CREATED) or setHttpStatus(int, String). RestResult.fail is a business result; verify HTTP status separately.
- Do not assume global exception advice, Spring Security or automatic transactions. Separate HTTP mapping from domain logic as complexity requires.
- MyBatis injected mappers auto-commit. For multi-step transactions use one manual SqlSession, commit only on success and roll back on failure. Avoid blocking I/O callbacks and unbounded task queues.

## Identity and ownership

Define status, success and failure data contract, including failed re-authentication of existing sessions. Authenticate before storing identity in Session. Derive owner from Session, not client inputs. Filter lists by owner; include owner and record ID in reads, updates and deletes; check affected rows. Test two independent cookie jars, cross-user access with real IDs, replay after logout and persistence after restart.

## Build and acceptance

Run `mvn clean compile` after annotations, injection or YAML changes. Inspect target/generated-sources/annotations/, SPI and startup logs. Test real success and failure requests with timeouts. Run the relevant tests and report actual results. For fat JARs merge META-INF/services/tech.smartboot.feat.cloud.CloudService per deployment guide. Never claim runtime verification from compilation alone.

Provide changed files, commands and actual outputs, unverified cases and decisions requiring human confirmation.
