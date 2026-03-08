package com.mycloud.vpc.control;

/**
 * Interface Element do Visitor pattern (GoF).
 *
 * <p>Implementada por todas as entidades declarativas do Intent Plane para permitir
 * que o {@link IntentVisitor} percorra a árvore de entidades sem acoplamento direto.
 */
public interface IntentElement {
    void accept(IntentVisitor visitor);
}
