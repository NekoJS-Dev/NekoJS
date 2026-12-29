package com.tkisor.nekojs.probe2.ir;

import java.util.ArrayList;
import java.util.List;

public class Commentable {

    /// Documentation lines in JSDoc tag form, one entry per source line or paragraph.
    public final List<String> comments = new ArrayList<>();

    public void addComment(String comment) {
        comments.add(comment);
    }
}
