package com.acme.saas;

import static com.tngtech.archunit.library.Architectures.layeredArchitecture;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

class ArchitectureTest {
  @Test
  void modulesHaveNoCycles() {
    var classes =
        new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("com.acme.saas");
    slices().matching("com.acme.saas.(*)..").should().beFreeOfCycles().check(classes);
  }

  @Test
  void webAndTenantInfrastructureDoNotDependOnEachOther() {
    var classes =
        new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("com.acme.saas.platform");
    layeredArchitecture()
        .consideringOnlyDependenciesInLayers()
        .layer("Web")
        .definedBy("..platform.web..")
        .layer("Tenant")
        .definedBy("..platform.tenant..")
        .whereLayer("Web")
        .mayNotBeAccessedByAnyLayer()
        .whereLayer("Tenant")
        .mayNotBeAccessedByAnyLayer()
        .check(classes);
  }

  @Test
  void organizationPersistenceRemainsInternalToItsModule() {
    var classes =
        new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("com.acme.saas");
    com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses()
        .that()
        .resideOutsideOfPackage("com.acme.saas.organizations..")
        .should()
        .dependOnClassesThat()
        .resideInAPackage("com.acme.saas.organizations.internal..")
        .check(classes);
  }

  @Test
  void projectAndTaskPersistenceRemainInternalToTheirModules() {
    var classes =
        new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("com.acme.saas");
    for (String module : java.util.List.of("projects", "tasks"))
      com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses()
          .that()
          .resideOutsideOfPackage("com.acme.saas." + module + "..")
          .should()
          .dependOnClassesThat()
          .resideInAPackage("com.acme.saas." + module + ".internal..")
          .check(classes);
  }
}
