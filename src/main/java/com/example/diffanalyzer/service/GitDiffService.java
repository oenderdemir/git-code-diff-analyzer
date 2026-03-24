package com.example.diffanalyzer.service;

import com.example.diffanalyzer.exception.DiffAnalysisException;
import com.example.diffanalyzer.util.GitContentReader;
import lombok.RequiredArgsConstructor;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.diff.DiffEntry;
import org.eclipse.jgit.diff.DiffFormatter;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.ObjectReader;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.revwalk.RevCommit;
import org.eclipse.jgit.revwalk.RevWalk;
import org.eclipse.jgit.treewalk.CanonicalTreeParser;
import org.eclipse.jgit.util.io.DisabledOutputStream;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Handles repository-level diff discovery and file-content retrieval.
 */
@Service
@RequiredArgsConstructor
public class GitDiffService {

    private final GitContentReader gitContentReader;

    public List<ChangedJavaFile> getChangedJavaFiles(String repoPath, String oldRevision, String newRevision) {
        try (Repository repository = openRepository(repoPath);
             ObjectReader reader = repository.newObjectReader();
             RevWalk revWalk = new RevWalk(repository);
             DiffFormatter diffFormatter = new DiffFormatter(DisabledOutputStream.INSTANCE)) {

            RevCommit oldCommit = revWalk.parseCommit(resolveCommit(repository, oldRevision));
            RevCommit newCommit = revWalk.parseCommit(resolveCommit(repository, newRevision));

            CanonicalTreeParser oldTree = new CanonicalTreeParser();
            oldTree.reset(reader, oldCommit.getTree());

            CanonicalTreeParser newTree = new CanonicalTreeParser();
            newTree.reset(reader, newCommit.getTree());

            diffFormatter.setRepository(repository);
            diffFormatter.setDetectRenames(true);

            return diffFormatter.scan(oldTree, newTree)
                    .stream()
                    .filter(this::isJavaDiff)
                    .map(this::toChangedJavaFile)
                    .toList();
        } catch (IOException exception) {
            throw new DiffAnalysisException("Failed to calculate Git diff entries", exception);
        }
    }

    public String readFileContent(String repoPath, String revision, String filePath) {
        try (Repository repository = openRepository(repoPath)) {
            return gitContentReader.readFileContent(repository, revision, filePath);
        } catch (IOException exception) {
            throw new DiffAnalysisException("Failed to open repository for reading file content", exception);
        }
    }

    public List<String> listJavaFilesAtRevision(String repoPath, String revision) {
        try (Repository repository = openRepository(repoPath)) {
            return gitContentReader.listJavaFiles(repository, revision);
        } catch (IOException exception) {
            throw new DiffAnalysisException("Failed to open repository for listing Java files", exception);
        }
    }

    private Repository openRepository(String repoPath) throws IOException {
        Path path = Path.of(repoPath).toAbsolutePath().normalize();
        if (!Files.exists(path)) {
            throw new DiffAnalysisException("Repository path does not exist: " + repoPath);
        }
        return Git.open(path.toFile()).getRepository();
    }

    private ObjectId resolveCommit(Repository repository, String revision) throws IOException {
        ObjectId objectId = repository.resolve(revision + "^{commit}");
        if (objectId == null) {
            throw new DiffAnalysisException("Revision could not be resolved: " + revision);
        }
        return objectId;
    }

    private boolean isJavaDiff(DiffEntry entry) {
        return isJavaPath(entry.getOldPath()) || isJavaPath(entry.getNewPath());
    }

    private boolean isJavaPath(String path) {
        return path != null
                && !DiffEntry.DEV_NULL.equals(path)
                && path.toLowerCase().endsWith(".java");
    }

    private ChangedJavaFile toChangedJavaFile(DiffEntry entry) {
        String oldPath = DiffEntry.DEV_NULL.equals(entry.getOldPath()) ? null : entry.getOldPath();
        String newPath = DiffEntry.DEV_NULL.equals(entry.getNewPath()) ? null : entry.getNewPath();
        return new ChangedJavaFile(oldPath, newPath, entry.getChangeType());
    }

    /**
     * Lightweight representation of one changed Java file between two revisions.
     */
    public record ChangedJavaFile(String oldPath, String newPath, DiffEntry.ChangeType changeType) {

        public String resolvedPath() {
            return newPath != null ? newPath : oldPath;
        }
    }
}
