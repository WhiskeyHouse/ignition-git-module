package com.axone_io.ignition.git.testing;

import com.inductiveautomation.ignition.gateway.clientcomm.ClientReqSession;
import com.inductiveautomation.ignition.gateway.rpc.RpcDelegate;

/**
 * Who may call the test RPC methods: a Designer session, and only for the project it has open.
 * Running tests executes project code on the gateway, so Vision clients and other projects'
 * Designers are refused.
 */
public final class RpcAccess {
    private RpcAccess() {
    }

    /** Checks the current RPC caller (from {@link RpcDelegate}'s per-call context). */
    public static void requireDesignerOf(String requestedProject) {
        ClientReqSession session = RpcDelegate.session();
        boolean designer = session != null && session.isDesigner();
        requireDesignerOf(designer, RpcDelegate.projectName(), requestedProject);
    }

    static void requireDesignerOf(boolean isDesigner, String sessionProject, String requestedProject) {
        if (!isDesigner) {
            throw new SecurityException("Tests can only be run from the Designer.");
        }
        if (sessionProject == null || !sessionProject.equals(requestedProject)) {
            throw new SecurityException("Tests can only be run for the Designer's open project.");
        }
    }
}
