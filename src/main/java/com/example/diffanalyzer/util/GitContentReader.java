package com.example.diffanalyzer.util;

import com.example.diffanalyzer.exception.DiffAnalysisException;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.ObjectLoader;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.revwalk.RevCommit;
import org.eclipse.jgit.revwalk.RevTree;
import org.eclipse.jgit.revwalk.RevWalk;
import org.eclipse.jgit.treewalk.TreeWalk;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Reads file contents from a Git repository at a specific revision.
 */
@Component
public class GitContentReader {

    public String readFileContent(Repository repository, String revision, String filePath) {
        if (filePath == null || filePath.isBlank()) {
            return "";
        }

        try {
            ObjectId commitId = repository.resolve(revision + "^{commit}");
            if (commitId == null) {
                throw new DiffAnalysisException("Revision could not be resolved: " + revision);
            }

            try (RevWalk revWalk = new RevWalk(repository)) {
                RevCommit commit = revWalk.parseCommit(commitId);
                RevTree tree = commit.getTree();
                TreeWalk treeWalk = TreeWalk.forPath(repository, filePath, tree);
                if (treeWalk == null) {
                    return "";
                }
                ObjectLoader loader = repository.open(treeWalk.getObjectId(0));
                return new String(loader.getBytes(), StandardCharsets.UTF_8);
            }
        } catch (IOException exception) {
            throw new DiffAnalysisException(
                    "Failed to read file content from repository for path: " + filePath,
                    exception);
        }
    }

    public List<String> listJavaFiles(Repository repository, String revision) {
        try {
            ObjectId commitId = repository.resolve(revision + "^{commit}");
            if (commitId == null) {
                throw new DiffAnalysisException("Revision could not be resolved: " + revision);
            }

            try (RevWalk revWalk = new RevWalk(repository)) {
                RevCommit commit = revWalk.parseCommit(commitId);
                RevTree tree = commit.getTree();
                List<String> javaFiles = new ArrayList<>();
                try (TreeWalk treeWalk = new TreeWalk(repository)) {
                    treeWalk.addTree(tree);
                    treeWalk.setRecursive(true);
                    while (treeWalk.next()) {
                        String path = treeWalk.getPathString();
                        if (path != null && path.toLowerCase().endsWith(".java")) {
                            javaFiles.add(path);
                        }
                    }
                }
                return javaFiles;
            }
        } catch (IOException exception) {
            throw new DiffAnalysisException("Failed to list Java files from repository", exception);
        }
    }
}
