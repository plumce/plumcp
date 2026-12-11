;   Copyright (c) Shantanu Kumar. All rights reserved.
;   The use and distribution terms for this software are covered by the
;   Eclipse Public License 1.0 (http://opensource.org/licenses/eclipse-1.0.php)
;   which can be found in the file LICENSE at the root of this distribution.
;   By using this software in any fashion, you are agreeing to be bound by
;   the terms of this license.
;   You must not remove this notice, or any other, from this software.


(ns plumcp.core.api.capability.skills-filesystem
  "Filesystem based skills capability features. This namespace needs
   YAML support."
  (:require
   #?(:cljs [plumcp.core.util-node :as un])
   #?(:clj [plumcp.core.util-java :as uj])
   [clojure.string :as str]
   [plumcp.core.api.capability :as cap]
   [plumcp.core.api.entity-gen :as eg]
   [plumcp.core.api.era26-entity-gen :as e26eg]
   [plumcp.core.schema.era26-schema-defs :as e26sd]
   [plumcp.core.schema.schema-defs :as sd]
   [plumcp.core.util :as u :refer [#?(:cljs slurp)]]
   [plumcp.core.util.crypto :as cr]
   [plumcp.core.util.filesystem :as fs]
   [plumcp.core.util.mime-type :as mt]
   [plumcp.core.util.yaml :as uy]))


(defn ^:async extract-frontmatter
  [file-path]
  (let [full-text (-> (slurp file-path)
                      u/do-await)
        text-lines (str/split-lines full-text)]
    (when-not (= "---" (first text-lines))
      (u/throw! "Missing YAML frontmatter opening delimiter"
                {:file file-path}))
    (if-let [end-index (->> text-lines
                            (map-indexed (fn [index item] [index item]))
                            (reduce (fn [_ [index line]]
                                      (when (and (pos? index)
                                                 (= "---" line))
                                        (reduced (dec index))))
                                    nil))]
      ;; return parsed frontmatter
      (->> (rest text-lines)
           (take end-index)
           (str/join "\n")
           uy/yaml-parse)
      (u/throw! "Missing YAML frontmatter closing delimiter"
                {:file file-path}))))


(defn ^:async discover-resources
  "Recursively discover files belonging to a skill."
  [skill-directory skill-name]
  (let [entries (fs/recursive-directory-entries skill-directory)]
    (->> entries
         (remove fs/is-symbolic-link?)
         (filter fs/is-file?)
         (mapv (^:async fn [file]
                 (e26eg/make-skill-resource
                  {:uri (->> (fs/relative-path skill-directory file)
                             (str "skill://" skill-name "/"))
                   :digest (let [digest-bytes (-> (slurp file)
                                                  u/do-await
                                                  cr/text->sha-256-digest
                                                  u/do-await)
                                 digest-str (->> digest-bytes
                                                 u/bytes->hex-lower-case
                                                 (str "sha256:"))]
                             digest-str)
                   :size (fs/file-size file)})))
         u/await-all)))


(defn ^{:async true
        :see [cap/make-skill-item]} make-skill-item-from-filesystem
  "Make a skills capability item based on a filesystem path."
  [fs-base-path fs-relative-path]
  (u/expected! fs-relative-path
               (fn [rp]
                 (let [filename (str fs-base-path "/" rp)]
                   #?(:cljs (un/file-exists? filename)
                      :clj (uj/file-exists? filename))
                   (fs/is-file? filename)))
               "relative-path must point to an existing file")
  (let [filename (str fs-base-path "/" fs-relative-path)
        frontmatter (u/do-await (extract-frontmatter filename))
        skill-name (:name frontmatter)
        skill-resources (-> fs-base-path
                            (discover-resources skill-name)
                            u/do-await)
        skill-uri-prefix (str "skill://" skill-name "/")
        skill (e26eg/make-skill
               {:uri (str skill-uri-prefix fs-relative-path)
                :frontmatter (e26eg/make-skill-frontmatter frontmatter)
                :resources skill-resources})
        read-opts (-> {}
                      (u/assoc-some
                       :mime-type (mt/filename->mime-type filename)))
        handler (^:async fn [{:keys [uri method]
                              :as kwargs}]
                  (condp = method
                    ;; method: skills/get
                    e26sd/method-skills-get
                    {:skill skill}
                    ;; method: resources/read
                    sd/method-resources-read
                    (let [uri-file (->> (u/stripl uri skill-uri-prefix)
                                        (str fs-base-path "/"))
                          contents (eg/make-text-resource-contents
                                    uri
                                    (-> (slurp uri-file)
                                        u/do-await)
                                    read-opts)]
                      {:contents [contents]})
                    ;; else error
                    (u/expected-enum! method
                                      #{e26sd/method-skills-get
                                        sd/method-resources-read})))]
    (cap/make-skill-item skill handler)))
