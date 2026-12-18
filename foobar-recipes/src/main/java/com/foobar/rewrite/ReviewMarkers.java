package com.foobar.rewrite;

import org.openrewrite.Cursor;
import org.openrewrite.java.tree.Comment;
import org.openrewrite.java.tree.Expression;
import org.openrewrite.java.tree.J;
import org.openrewrite.java.tree.Space;
import org.openrewrite.java.tree.TextComment;
import org.openrewrite.marker.SearchResult;

import java.util.Iterator;

/**
 * Shared helper for marking unsafe RestTemplate patterns for manual review while preserving
 * strict recipe idempotency both in-memory and across re-parsed source files on disk.
 */
final class ReviewMarkers {

    static final String MARKER_PREFIX = "REVIEW[RestTemplate]: ";

    private ReviewMarkers() {
    }

    static <J2 extends J> J2 markForManualReview(J2 tree, Cursor cursor, String reason) {
        if (isAlreadyMarked(tree, cursor)) {
            return tree;
        }
        return SearchResult.found(tree, MARKER_PREFIX + reason);
    }

    static boolean isAlreadyMarked(J tree, Cursor cursor) {
        if (hasSearchResultMarker(tree) || hasReviewComment(tree.getPrefix())) {
            return true;
        }
        if (tree instanceof J.MethodInvocation mi) {
            Expression select = mi.getSelect();
            while (select != null) {
                if (hasSearchResultMarker(select) || hasReviewComment(select.getPrefix())) {
                    return true;
                }
                if (select instanceof J.MethodInvocation innerMi) {
                    select = innerMi.getSelect();
                } else {
                    break;
                }
            }
        }
        if (tree instanceof J.NewClass nc && nc.getClazz() != null && hasReviewComment(nc.getClazz().getPrefix())) {
            return true;
        }

        if (cursor == null) {
            return false;
        }

        J child = tree;
        Iterator<Object> path = cursor.getPath();
        while (path.hasNext()) {
            Object ancestor = path.next();
            if (ancestor == tree || !(ancestor instanceof J ancestorJ)) {
                continue;
            }
            if (ancestorJ instanceof J.MethodInvocation outerMi
                    && outerMi.getSelect() != null
                    && outerMi.getSelect().getId().equals(child.getId())) {
                if (hasSearchResultMarker(outerMi) || hasReviewComment(outerMi.getPrefix())) {
                    return true;
                }
                child = outerMi;
                continue;
            }
            if (ancestorJ instanceof J.Binary bin
                    && bin.getLeft().getId().equals(child.getId())) {
                if (hasSearchResultMarker(bin) || hasReviewComment(bin.getPrefix())) {
                    return true;
                }
                child = bin;
                continue;
            }
            if (ancestorJ instanceof J.Parentheses<?> parens
                    && parens.getTree() instanceof J inner
                    && inner.getId().equals(child.getId())) {
                if (hasSearchResultMarker(parens) || hasReviewComment(parens.getPrefix())) {
                    return true;
                }
                child = parens;
                continue;
            }
            if (ancestorJ instanceof J.Assignment assign
                    && assign.getAssignment().getId().equals(child.getId())) {
                if (hasReviewComment(assign.getPadding().getAssignment().getBefore())
                        || hasReviewComment(assign.getPrefix())) {
                    return true;
                }
            } else if (ancestorJ instanceof J.VariableDeclarations.NamedVariable nv
                    && nv.getInitializer() != null
                    && nv.getInitializer().getId().equals(child.getId())) {
                if (nv.getPadding().getInitializer() != null
                        && hasReviewComment(nv.getPadding().getInitializer().getBefore())) {
                    return true;
                }
                if (hasReviewComment(nv.getPrefix())) {
                    return true;
                }
                child = nv;
                continue;
            } else if (ancestorJ instanceof J.VariableDeclarations vd) {
                if (hasReviewComment(vd.getPrefix())) {
                    return true;
                }
            } else if (ancestorJ instanceof J.Return ret
                    && ret.getExpression() != null
                    && ret.getExpression().getId().equals(child.getId())) {
                if (hasReviewComment(ret.getPrefix())) {
                    return true;
                }
            }
            break;
        }
        return false;
    }

    private static boolean hasSearchResultMarker(J tree) {
        return tree.getMarkers()
                .findFirst(SearchResult.class)
                .map(sr -> sr.getDescription() != null && sr.getDescription().contains(MARKER_PREFIX))
                .orElse(false);
    }

    static boolean hasReviewComment(Space space) {
        if (space == null) {
            return false;
        }
        for (Comment comment : space.getComments()) {
            if (comment instanceof TextComment tc && tc.getText().contains(MARKER_PREFIX)) {
                return true;
            }
        }
        return false;
    }
}
