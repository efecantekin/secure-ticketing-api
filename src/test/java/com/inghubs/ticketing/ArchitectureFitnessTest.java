package com.inghubs.ticketing;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import jakarta.persistence.Entity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Service;
import org.springframework.web.bind.annotation.RestController;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.*;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

@AnalyzeClasses(packages = "com.inghubs.ticketing", importOptions = ImportOption.DoNotIncludeTests.class)
public class ArchitectureFitnessTest {

    @ArchTest
    static final ArchRule controllers_should_not_access_repositories_directly =
            noClasses()
                    .that().areAnnotatedWith(RestController.class)
                    .should().dependOnClassesThat().areAssignableTo(JpaRepository.class)
                    .because("Controllers must delegate business logic and data access to Service layer");

    @ArchTest
    static final ArchRule entities_should_not_depend_on_web_or_service_layers =
            noClasses()
                    .that().areAnnotatedWith(Entity.class)
                    .should().dependOnClassesThat().areAnnotatedWith(RestController.class)
                    .orShould().dependOnClassesThat().areAnnotatedWith(Service.class)
                    .because("Domain entities must remain independent of web and service layers");

    @ArchTest
    static final ArchRule services_should_not_depend_on_controllers =
            noClasses()
                    .that().areAnnotatedWith(Service.class)
                    .should().dependOnClassesThat().areAnnotatedWith(RestController.class)
                    .because("Service layer must not depend on presentation/controller layer");

    @ArchTest
    static final ArchRule domain_packages_should_be_free_of_cycles =
            slices()
                    .matching("com.inghubs.ticketing.(*)..")
                    .should().beFreeOfCycles()
                    .because("Modular slices must not have circular dependencies");
}