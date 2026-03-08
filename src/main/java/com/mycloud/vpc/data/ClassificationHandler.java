package com.mycloud.vpc.data;

import com.mycloud.vpc.intent.Attachment;
import com.mycloud.vpc.intent.NetworkContext;
import com.mycloud.vpc.intent.VirtualNetwork;
import com.mycloud.vpc.repository.AttachmentRepository;
import com.mycloud.vpc.repository.VirtualNetworkRepository;

import java.util.Optional;

/**
 * First handler in the {@link PacketPipeline}.
 *
 * <p>Identifies the source {@link Attachment} by its pre-set attachmentId, derives the
 * {@link NetworkContext} (VNI + attachmentId) from the owning {@link VirtualNetwork}, and
 * populates {@link PacketContext#setNetworkContext} before passing control to the next handler.
 *
 * <p>If the source attachment cannot be resolved, the packet is rejected immediately and
 * the pipeline is halted.
 *
 * <p>Requirements: 9.2
 */
public class ClassificationHandler extends AbstractPipelineHandler {

    private final AttachmentRepository attachmentRepo;
    private final VirtualNetworkRepository vnRepo;

    public ClassificationHandler(AttachmentRepository attachmentRepo,
                                  VirtualNetworkRepository vnRepo) {
        this.attachmentRepo = attachmentRepo;
        this.vnRepo = vnRepo;
    }

    @Override
    public String name() {
        return "ClassificationHandler";
    }

    @Override
    public boolean handle(PacketContext ctx) {
        String attachmentId = ctx.getSourceAttachmentId();
        if (attachmentId == null) {
            reject(ctx, "No source attachment ID provided");
            return false;
        }

        Optional<Attachment> attachmentOpt = attachmentRepo.findById(attachmentId);
        if (attachmentOpt.isEmpty()) {
            reject(ctx, "Source attachment not found: " + attachmentId);
            return false;
        }

        Attachment attachment = attachmentOpt.get();

        Optional<VirtualNetwork> vnOpt = vnRepo.findById(attachment.virtualNetworkId());
        if (vnOpt.isEmpty()) {
            reject(ctx, "VirtualNetwork not found: " + attachment.virtualNetworkId());
            return false;
        }

        VirtualNetwork vn = vnOpt.get();
        ctx.setNetworkContext(new NetworkContext(vn.vni(), attachment.attachmentId()));

        PipelineHandler next = getNext();
        if (next != null) {
            return next.handle(ctx);
        }
        return true;
    }

    private void reject(PacketContext ctx, String reason) {
        ctx.setAction(FlowAction.REJECT);
        ctx.setRejectionReason(reason);
    }
}
