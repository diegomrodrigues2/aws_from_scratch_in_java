package com.mycloud.compute.vmm;

import net.jqwik.api.*;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Tests for {@link ContainerRuntimeConfig}.
 *
 * <p>Covers:
 * <ul>
 *   <li>Property 1: Config validation rejects invalid CLI binary names (Req 1.2)</li>
 *   <li>Unit tests for default values (Req 1.1)</li>
 *   <li>Unit tests for immutability (Req 1.3)</li>
 * </ul>
 */
class ContainerRuntimeConfigTest {

    // -------------------------------------------------------------------------
    // Property 1: Config validation rejects invalid CLI binary names
    // Feature: container-runtime-provider, Property 1: Config validation rejects invalid CLI binary names
    // -------------------------------------------------------------------------

    /**
     * For any null, empty, or blank string, constructing a ContainerRuntimeConfig
     * with that string as the CLI binary name must throw IllegalArgumentException.
     *
     * <p><b>Validates: Requirement 1.2</b>
     */
    @Property(tries = 100)
    void configRejectsInvalidCliBinaryNames(@ForAll("invalidCliBinaryNames") String cliBinary) {
        assertThrows(IllegalArgumentException.class,
            () -> new ContainerRuntimeConfig(cliBinary, 30),
            "Expected IllegalArgumentException for cliBinary: " + cliBinary);
    }

    /**
     * Provides null, empty strings, and whitespace-only strings.
     */
    @Provide
    Arbitrary<String> invalidCliBinaryNames() {
        Arbitrary<String> empty = Arbitraries.just("");
        Arbitrary<String> nullValue = Arbitraries.just(null);
        // Whitespace-only strings: 1–20 chars of spaces, tabs, newlines
        Arbitrary<String> whitespaceOnly = Arbitraries
            .strings()
            .withChars(' ', '\t', '\n', '\r')
            .ofMinLength(1)
            .ofMaxLength(20);
        return Arbitraries.oneOf(nullValue, empty, whitespaceOnly);
    }

    // -------------------------------------------------------------------------
    // Unit tests: default values (Req 1.1)
    // -------------------------------------------------------------------------

    @Test
    void defaultConstructorUsesFinchBinary() {
        ContainerRuntimeConfig config = new ContainerRuntimeConfig();
        assertEquals("finch", config.cliBinary());
    }

    @Test
    void defaultConstructorUsesThirtySecondTimeout() {
        ContainerRuntimeConfig config = new ContainerRuntimeConfig();
        assertEquals(30, config.timeoutSeconds());
    }

    @Test
    void customConstructorPreservesValues() {
        ContainerRuntimeConfig config = new ContainerRuntimeConfig("nerdctl", 60);
        assertEquals("nerdctl", config.cliBinary());
        assertEquals(60, config.timeoutSeconds());
    }

    // -------------------------------------------------------------------------
    // Unit tests: immutability (Req 1.3)
    // -------------------------------------------------------------------------

    @Test
    void classIsFinal() {
        assertTrue(Modifier.isFinal(ContainerRuntimeConfig.class.getModifiers()),
            "ContainerRuntimeConfig must be a final class");
    }

    @Test
    void allFieldsAreFinal() {
        for (Field field : ContainerRuntimeConfig.class.getDeclaredFields()) {
            assertTrue(Modifier.isFinal(field.getModifiers()),
                "Field '" + field.getName() + "' must be final for immutability");
        }
    }

    @Test
    void noSetterMethodsExist() {
        long setterCount = java.util.Arrays.stream(ContainerRuntimeConfig.class.getMethods())
            .filter(m -> m.getName().startsWith("set"))
            .count();
        assertEquals(0, setterCount, "ContainerRuntimeConfig must not expose any setter methods");
    }
}
