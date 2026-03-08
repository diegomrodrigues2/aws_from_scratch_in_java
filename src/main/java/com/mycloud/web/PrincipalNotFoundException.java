package com.mycloud.web;

/**
 * Thrown when the requested IAM principal does not exist.
 */
public class PrincipalNotFoundException extends NotFoundException {

    public PrincipalNotFoundException(String principalId) {
        super("PrincipalNotFoundException", "Principal '" + principalId + "' not found");
    }
}
