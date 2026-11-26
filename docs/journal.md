# Weekly journal

One short retrospective per week: what I learned, what was hard, what's next.

## Week 0
- Learned:
1. Structural & Physical Differences

In Java, you use a single Maven pom.xml (or multi-module Maven) and separate layers primarily using packages (com.bank.accounts.domain). In C#, you use a Solution (.sln) that groups multiple independent Projects (.csproj), which compile into separate .dll files.

Your Java Setup (Package-based separation)

Equivalent C# .NET Setup (Project/Assembly-based separation)

In .NET, each layer or module is typically its own .csproj project inside a src/ folder so the compiler strictly enforces dependency rules (e.g., Domain cannot reference Infrastructure).

2. Layer-by-Layer Translation


Java Spring Boot Layer	C# .NET Equivalent	Key Differences in .NET
pom.xml (Maven)	.sln & .csproj (NuGet)	Dependencies are managed per .csproj via NuGet packages, or centrally using Directory.Packages.props.
domain	*.Domain	Uses C# records for immutable Value Objects and sealed classes for Entities. Often uses MediatR to dispatch Domain Events.
application	*.Application	Uses MediatR for CQRS (IRequest, IRequestHandler) and FluentValidation instead of JSR-380 (@Valid).
infra	*.Infrastructure	Uses Entity Framework Core (EF Core) instead of Spring Data JPA/Hibernate, or Dapper for high-performance banking queries.
web	*.WebApi / Presentation	Instead of separate web folders inside each module, .NET usually has one host Web API project that routes to all modules via ASP.NET Core Controllers or Minimal APIs.
api (in Customers)	*.Contracts / *.PublicApi	Because C# uses separate .csproj assemblies, Accounts.Application cannot see Customers.Domain unless explicitly referenced. A Customers.Contracts project holds public DTOs and integration events shared across modules.


3. Key Architectural Differences in .NET Banking Apps

• Strict Compiler Enforcement (internal keyword): In Java, unless you use Java 9+ modules (module-info.java) or ArchUnit tests, Accounts can accidentally import classes from Customers.infra. In C#, classes in Customers.Infrastructure can be marked internal, making it impossible at compile time for Accounts to access them.
• Single Entry Point (Composition Root): In Spring Boot, @SpringBootApplication scans all packages automatically. In .NET, the single BankingApp.WebApi project acts as the Composition Root, where each module registers its own services via extension methods (e.g., builder.Services.AddAccountsModule();).
• Vertical Slice Architecture Trend: Modern .NET banking applications increasingly group code by feature rather than technical folders (Domain, Application, Infra). For example: Features/Accounts/OpenAccount/ contains the endpoint, validation, command, and database query in one file or folder.
If you'd like to explore this further, let me know if you want to see:
• Code examples comparing a Spring Boot @Service / @RestController to a .NET CQRS handler and Minimal API
• How EF Core handles banking transactions and concurrency compared to Spring Data JPA
• Whether you are migrating this Java app to .NET or designing a new system from scratch

 
# Weekly journal

One short retrospective per week: what I learned, what was hard, what's next.

## Week 1
- Learned:
Coming from C#/.NET, most of Week 1 was mapping what I already know onto Java and Spring. The concepts mostly carry over, and the differences are worth knowing.

Language features

Java records work like C# records, but the accessors are fullName() rather than FullName. I used them for request and response bodies.
Sealed classes with permits, combined with a pattern-matching switch, give compiler-checked exhaustiveness. Adding a new subclass without handling it breaks the build, which C# doesn't enforce for type patterns.
Switch expressions over enums must cover every constant, so removing the CLOSED case in AccountStatus.canTransitionTo fails at compile time.
Optional<T> with .orElseThrow(...) replaces nullable returns and ?? throw, and stream().filter().map().toList() is the equivalent of LINQ.

Spring and web layer

@Service, @Repository and @Component are found by scanning, where .NET registers them explicitly in IServiceCollection. Constructor injection works the same way.
Spring beans are singletons by default, which is not the same as the AddScoped default I'm used to.
@RestController and @Valid with @NotBlank/@Email map to [ApiController] and DataAnnotations.
@RestControllerAdvice with ProblemDetail is the equivalent of exception-handling middleware returning ProblemDetails, which gave me consistent 400/409/422 responses.
Injecting java.time.Clock (like TimeProvider) makes time-dependent rules testable.

Design ideas

Modules talk through api packages. AccountService depends on the CustomerDirectory interface, not on Customer or its repository, which is why the service test can fake it with a short lambda. Week 9's ArchUnit test will enforce this.
Domain classes (Customer, Account) have no Spring annotations, so their rules are tested with plain new and a fixed clock. That should keep the tests stable when JPA mapping arrives in Week 2.

Testing

JUnit 5 (@Test, @ParameterizedTest) maps to xUnit, and AssertJ maps to FluentAssertions.
@WebMvcTest with MockMvc is a lighter version of WebApplicationFactory with a mocked service.
Parameterized tests report each failing row separately, which makes bad table entries easy to spot.  

# Weekly journal

One short retrospective per week: what I learned, what was hard, what's next.

## Week 2
- Learned:
