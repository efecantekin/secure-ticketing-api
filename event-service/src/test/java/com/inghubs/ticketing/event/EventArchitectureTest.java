package com.inghubs.ticketing.event;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.repository.Repository;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noFields;

class EventArchitectureTest {

    private final JavaClasses classes = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("com.inghubs.ticketing");

    @Test
    void controllersDoNotAccessRepositoriesDirectly() {
        noClasses().that().haveSimpleNameEndingWith("Controller")
                .should().dependOnClassesThat().areAssignableTo(Repository.class)
                .check(classes);
    }

    @Test
    void servicesDoNotDependOnControllers() {
        noClasses().that().haveSimpleNameEndingWith("Service")
                .should().dependOnClassesThat().haveSimpleNameEndingWith("Controller")
                .check(classes);
    }

    @Test
    void sharedModuleDoesNotDependOnServices() {
        noClasses().that().resideInAnyPackage(
                        "com.inghubs.ticketing.common..", "com.inghubs.ticketing.security..",
                        "com.inghubs.ticketing.audit..", "com.inghubs.ticketing.outbox..",
                        "com.inghubs.ticketing.ratelimit..", "com.inghubs.ticketing.config..")
                .should().dependOnClassesThat().resideInAnyPackage("com.inghubs.ticketing.event..")
                .check(classes);
    }

    @Test
    void constructorInjectionOnly() {
        noFields().should().beAnnotatedWith(Autowired.class).check(classes);
    }
}
