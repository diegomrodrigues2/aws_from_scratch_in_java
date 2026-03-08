package com.mycloud.vpc.control;

import com.mycloud.vpc.intent.Attachment;
import com.mycloud.vpc.intent.NetworkAcl;
import com.mycloud.vpc.intent.RouteDomain;
import com.mycloud.vpc.intent.SecurityGroup;
import com.mycloud.vpc.intent.Subnet;
import com.mycloud.vpc.intent.VirtualNetwork;

/**
 * Interface Visitor (GoF) para percorrer a árvore de entidades declarativas do Intent Plane.
 *
 * <p>O {@link com.mycloud.vpc.control.RuleCompiler} implementa esta interface para produzir
 * estado derivado ({@link CompiledAttachmentState}) a partir das entidades declarativas.
 */
public interface IntentVisitor {
    void visit(VirtualNetwork vn);
    void visit(Subnet subnet);
    void visit(RouteDomain routeDomain);
    void visit(SecurityGroup sg);
    void visit(NetworkAcl nacl);
    void visit(Attachment attachment);
}
