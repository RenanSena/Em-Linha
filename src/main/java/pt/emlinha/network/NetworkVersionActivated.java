package pt.emlinha.network;

/** Published when a new network version becomes the operator's active one; delivered after commit. */
public record NetworkVersionActivated(String operatorSlug, long feedVersionId) {
}
