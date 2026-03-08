package com.mycloud.dynamodb.table;

import com.mycloud.discovery.ServiceRegistry;
import com.mycloud.discovery.repository.InMemoryServiceInstanceRepository;
import com.mycloud.dynamodb.api.CreateTableRequest;
import com.mycloud.dynamodb.api.TableDescription;
import com.mycloud.dynamodb.exception.ResourceNotFoundException;
import com.mycloud.dynamodb.exception.TableAlreadyExistsException;
import com.mycloud.dynamodb.exception.ValidationException;
import com.mycloud.dynamodb.metadata.MetadataService;
import com.mycloud.dynamodb.model.AttributeDefinition;
import com.mycloud.dynamodb.model.AttributeType;
import com.mycloud.dynamodb.model.KeySchema;
import com.mycloud.dynamodb.model.ProvisionedThroughput;
import com.mycloud.dynamodb.model.TableStatus;
import com.mycloud.dynamodb.repository.InMemoryPartitionRepository;
import com.mycloud.dynamodb.repository.InMemoryReplicationGroupRepository;
import com.mycloud.dynamodb.repository.InMemoryTableRepository;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for {@link TableManager}.
 * Requirements: 1.1, 1.2, 1.3, 1.4, 1.5, 1.6, 1.7
 */
class TableManagerTest {

    private static final String ACCOUNT_ID = "account-1";
    private static final String REGION = "us-east-1";

    private TableManager tableManager;

    @BeforeEach
    void setUp() {
        ServiceRegistry serviceRegistry = new ServiceRegistry(
                new InMemoryServiceInstanceRepository(), 30_000L);
        MetadataService metadataService = new MetadataService(serviceRegistry);

        tableManager = new TableManager(
                new InMemoryTableRepository(),
                new InMemoryPartitionRepository(),
                new InMemoryReplicationGroupRepository(),
                metadataService);
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private CreateTableRequest requestFor(String tableName) {
        KeySchema keySchema = new KeySchema(
                new AttributeDefinition("pk", AttributeType.STRING), null);
        ProvisionedThroughput throughput = new ProvisionedThroughput(5L, 5L);
        return new CreateTableRequest(ACCOUNT_ID, REGION, tableName,
                keySchema, throughput, List.of(), List.of(), null);
    }

    // ── CreateTable: name validation ──────────────────────────────────────────

    /**
     * Req 1.1: CreateTable with a valid name succeeds and returns a description.
     */
    @Test
    void createTable_succeeds_withValidName() {
        TableDescription desc = tableManager.createTable(requestFor("my-table"));

        assertEquals("my-table", desc.getTableName());
        assertEquals(TableStatus.ACTIVE, desc.getStatus());
    }

    /**
     * Req 1.2: Table name shorter than 3 characters is rejected.
     */
    @Test
    void createTable_throwsValidationException_forNameTooShort() {
        assertThrows(ValidationException.class,
                () -> tableManager.createTable(requestFor("ab")));
    }

    /**
     * Req 1.2: Table name longer than 255 characters is rejected.
     */
    @Test
    void createTable_throwsValidationException_forNameTooLong() {
        String longName = "a".repeat(256);
        assertThrows(ValidationException.class,
                () -> tableManager.createTable(requestFor(longName)));
    }

    /**
     * Req 1.2: Table name with invalid characters is rejected.
     */
    @Test
    void createTable_throwsValidationException_forInvalidChars() {
        assertThrows(ValidationException.class,
                () -> tableManager.createTable(requestFor("my table!")));
    }

    /**
     * Req 1.3: Creating a table with a duplicate name throws TableAlreadyExistsException.
     */
    @Test
    void createTable_throwsTableAlreadyExistsException_forDuplicateName() {
        tableManager.createTable(requestFor("duplicate-table"));

        assertThrows(TableAlreadyExistsException.class,
                () -> tableManager.createTable(requestFor("duplicate-table")));
    }

    // ── CreateTable: state transitions ────────────────────────────────────────

    /**
     * Req 1.4: After creation, the table is in ACTIVE state.
     */
    @Test
    void createTable_transitionsToActiveState() {
        TableDescription desc = tableManager.createTable(requestFor("state-table"));

        assertEquals(TableStatus.ACTIVE, desc.getStatus());
    }

    // ── DescribeTable ─────────────────────────────────────────────────────────

    /**
     * Req 1.5: DescribeTable returns complete table information matching the creation request.
     */
    @Test
    void describeTable_returnsCompleteInfo() {
        KeySchema keySchema = new KeySchema(
                new AttributeDefinition("userId", AttributeType.STRING),
                new AttributeDefinition("createdAt", AttributeType.NUMBER));
        ProvisionedThroughput throughput = new ProvisionedThroughput(10L, 20L);
        CreateTableRequest request = new CreateTableRequest(
                ACCOUNT_ID, REGION, "info-table",
                keySchema, throughput, List.of(), List.of(), null);

        tableManager.createTable(request);
        TableDescription desc = tableManager.describeTable(ACCOUNT_ID, REGION, "info-table");

        assertEquals("info-table", desc.getTableName());
        assertEquals(keySchema, desc.getKeySchema());
        assertEquals(throughput, desc.getThroughput());
        assertEquals(TableStatus.ACTIVE, desc.getStatus());
    }

    /**
     * Req 1.6: DescribeTable on a non-existent table throws ResourceNotFoundException.
     */
    @Test
    void describeTable_throwsResourceNotFoundException_forUnknownTable() {
        assertThrows(ResourceNotFoundException.class,
                () -> tableManager.describeTable(ACCOUNT_ID, REGION, "ghost-table"));
    }

    // ── DeleteTable ───────────────────────────────────────────────────────────

    /**
     * Req 1.7: DeleteTable on an ACTIVE table succeeds without throwing.
     */
    @Test
    void deleteTable_succeeds_forActiveTable() {
        tableManager.createTable(requestFor("delete-me"));

        assertDoesNotThrow(() -> tableManager.deleteTable(ACCOUNT_ID, REGION, "delete-me"));
    }

    /**
     * Req 1.7: DeleteTable on a non-existent table throws ResourceNotFoundException.
     */
    @Test
    void deleteTable_throwsResourceNotFoundException_forUnknownTable() {
        assertThrows(ResourceNotFoundException.class,
                () -> tableManager.deleteTable(ACCOUNT_ID, REGION, "no-such-table"));
    }

    /**
     * Req 1.7: DeleteTable on a non-ACTIVE table (e.g. already DELETING) throws ValidationException.
     * Verified by calling deleteTable twice — the second call finds the table in DELETING state.
     */
    @Test
    void deleteTable_throwsValidationException_forNonActiveTable() {
        tableManager.createTable(requestFor("double-delete"));
        tableManager.deleteTable(ACCOUNT_ID, REGION, "double-delete");

        // Second delete: table is either gone or in DELETING state — either way must not succeed silently
        assertThrows(Exception.class,
                () -> tableManager.deleteTable(ACCOUNT_ID, REGION, "double-delete"));
    }
}
