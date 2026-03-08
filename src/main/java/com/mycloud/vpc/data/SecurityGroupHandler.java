package com.mycloud.vpc.data;

import com.mycloud.vpc.control.CompiledAttachmentState;
import com.mycloud.vpc.intent.SecurityGroupRule;
import com.mycloud.vpc.repository.CompiledStateRepository;

import java.util.List;
import java.util.Optional;

/**
 * Evaluates SecurityGroup rules using the Strategy pattern.
 * Delegates to {@link SecurityGroupEvaluator} for the actual rule evaluation logic,
 * and wires the {@link ConntrackTable} for stateful return-traffic tracking.
 *
 * <p>Fail-open behaviour: if no {@link CompiledAttachmentState} is found for the source
 * Attachment, the handler passes the packet to the next stage rather than rejecting it.
 *
 * <p>Requirements: 5.7, 9.4
 */
public class SecurityGroupHandler extends AbstractPipelineHandler {

    private final CompiledStateRepository compiledStateRepo;
    private final SecurityGroupEvaluator evaluator;
    private final ConntrackTable conntrack;

    public SecurityGroupHandler(CompiledStateRepository compiledStateRepo,
                                SecurityGroupEvaluator evaluator,
                                ConntrackTable conntrack) {
        this.compiledStateRepo = compiledStateRepo;
        this.evaluator = evaluator;
        this.conntrack = conntrack;
    }

    @Override
    public String name() {
        return "SecurityGroupHandler";
    }

    @Override
    public boolean handle(PacketContext ctx) {
        if (ctx.getSourceAttachmentId() == null) {
            ctx.setAction(FlowAction.REJECT);
            ctx.setRejectionReason("SecurityGroupHandler: missing sourceAttachmentId");
            return false;
        }

        Optional<CompiledAttachmentState> stateOpt =
                compiledStateRepo.findByAttachmentId(ctx.getSourceAttachmentId());

        if (stateOpt.isEmpty()) {
            // No compiled state — fail open: pass to next handler
            PipelineHandler next = getNext();
            return next == null || next.handle(ctx);
        }

        List<SecurityGroupRule> sgRules = stateOpt.get().expandedSgRules();
        FlowAction result = evaluator.evaluate(ctx, sgRules, conntrack);

        if (result == FlowAction.REJECT) {
            ctx.setAction(FlowAction.REJECT);
            ctx.setRejectionReason("SecurityGroup denied the packet");
            return false;
        }

        PipelineHandler next = getNext();
        return next == null || next.handle(ctx);
    }
}
