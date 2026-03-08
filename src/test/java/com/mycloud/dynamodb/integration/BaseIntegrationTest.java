package com.mycloud.dynamodb.integration;

import com.mycloud.dynamodb.DynamoDBServiceContext;
import com.mycloud.dynamodb.api.DynamoDBClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.TestInstance;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Base class for all DynamoDB integration tests.
 * 
 * <p>Provides:
 * <ul>
 *   <li>TestClusterManager instance for cluster lifecycle management</li>
 *   <li>DynamoDBClient instance for API calls</li>
 *   <li>uniqueTableName(String prefix) method for UUID-suffixed table names</li>
 *   <li>@AfterEach cleanup() method that deletes all tables created in the test</li>
 * </ul>
 * 
 * <p>All StorageNodes are launched exclusively via com.mycloud.compute.ComputeServiceFactory
 * configured with ContainerVMMProviderFactory using finch as the container runtime.
 * 
 * <p>Requirements: 1.1, 1.2, 1.3, 1.4, NF-2.1, NF-2.2
 */
@Tag("integration")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public abstract class BaseIntegrationTest {

    protected TestClusterManager cluster;
    protected DynamoDBClient client;
    
    private final List<String> createdTables = new ArrayList<>();

    /**
     * Starts the test cluster before all tests in the class.
     * Default configuration: 3 nodes in distinct availability zones.
     */
    @BeforeAll
    void setUpCluster() {
        cluster = new TestClusterManager();
        cluster.startCluster(3);
        client = cluster.client();
    }

    /**
     * Generates a unique table name with UUID suffix to ensure test isolation.
     * 
     * @param prefix the table name prefix
     * @return unique table name in format: prefix-UUID
     */
    protected String uniqueTableName(String prefix) {
        String tableName = prefix + "-" + UUID.randomUUID().toString();
        createdTables.add(tableName);
        return tableName;
    }

    /**
     * Cleans up all tables created during the test.
     * Executes after each test method to ensure test isolation.
     * 
     * <p>Requirements: NF-2.1, NF-2.2
     */
    @AfterEach
    void cleanup() {
        for (String tableName : createdTables) {
            try {
                client.deleteTable(tableName);
            } catch (Exception e) {
                // Log but don't fail cleanup if table doesn't exist or is already deleted
                System.err.println("Failed to delete table " + tableName + ": " + e.getMessage());
            }
        }
        createdTables.clear();
    }

    /**
     * Returns the DynamoDB service context for advanced test scenarios.
     */
    protected DynamoDBServiceContext context() {
        return cluster.context();
    }
}
