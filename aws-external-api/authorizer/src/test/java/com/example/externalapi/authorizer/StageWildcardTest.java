package com.example.externalapi.authorizer;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class StageWildcardTest {

    @Test
    void replacesMethodAndPathWithStageWildcard() {
        String methodArn = "arn:aws:execute-api:us-east-1:123456789012:abc123/prod/GET/orders/42";
        assertEquals(
                "arn:aws:execute-api:us-east-1:123456789012:abc123/prod/*/*",
                AuthorizerSupport.stageWildcard(methodArn));
    }

    @Test
    void keepsStageWhenMethodArnEndsAtTheStage() {
        String methodArn = "arn:aws:execute-api:us-east-1:123456789012:abc123/prod";
        assertEquals(
                "arn:aws:execute-api:us-east-1:123456789012:abc123/prod/*/*",
                AuthorizerSupport.stageWildcard(methodArn));
    }

    @Test
    void rejectsMissingMethodArn() {
        IllegalStateException missing = assertThrows(
                IllegalStateException.class,
                () -> AuthorizerSupport.stageWildcard(null));
        assertEquals("methodArn is missing", missing.getMessage());

        IllegalStateException blank = assertThrows(
                IllegalStateException.class,
                () -> AuthorizerSupport.stageWildcard("   "));
        assertEquals("methodArn is missing", blank.getMessage());
    }

    @Test
    void rejectsMethodArnWithoutStage() {
        IllegalStateException noSlash = assertThrows(
                IllegalStateException.class,
                () -> AuthorizerSupport.stageWildcard("arn:aws:execute-api:us-east-1:123456789012:abc123"));
        assertEquals("methodArn has no stage", noSlash.getMessage());

        IllegalStateException emptyStage = assertThrows(
                IllegalStateException.class,
                () -> AuthorizerSupport.stageWildcard("arn:aws:execute-api:us-east-1:123456789012:abc123/"));
        assertEquals("methodArn has no stage", emptyStage.getMessage());

        IllegalStateException emptyStageBeforePath = assertThrows(
                IllegalStateException.class,
                () -> AuthorizerSupport.stageWildcard("arn:aws:execute-api:us-east-1:123456789012:abc123//GET/orders"));
        assertEquals("methodArn has no stage", emptyStageBeforePath.getMessage());
    }
}
