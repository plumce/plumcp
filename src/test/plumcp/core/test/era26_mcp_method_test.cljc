;   Copyright (c) Shantanu Kumar. All rights reserved.
;   The use and distribution terms for this software are covered by the
;   Eclipse Public License 1.0 (http://opensource.org/licenses/eclipse-1.0.php)
;   which can be found in the file LICENSE at the root of this distribution.
;   By using this software in any fashion, you are agreeing to be bound by
;   the terms of this license.
;   You must not remove this notice, or any other, from this software.


(ns plumcp.core.test.era26-mcp-method-test
  (:require
   [clojure.test :refer [deftest is testing]]
   [plumcp.core.api.capability :as cap]
   [plumcp.core.api.capability.skills-filesystem :as csf]
   [plumcp.core.api.entity-gen :as eg]
   [plumcp.core.api.entity-support :as es]
   [plumcp.core.api.era26-entity-gen :as e26eg]
   [plumcp.core.deps.runtime :as rt]
   [plumcp.core.impl.era26-impl-method :as e26im]
   [plumcp.core.impl.impl-capability :as ic]
   [plumcp.core.schema.era26-schema-defs :as e26sd]
   [plumcp.core.test.test-support :as ts]
   [plumcp.core.util :as u :refer #?(:cljs [format slurp]
                                     :clj [])]
   [plumcp.core.impl.impl-method :as im]))


(deftest ^:async server-discover-test
  (let [client-capabilities (e26eg/make-client-capabilities)
        server-capabilities (e26eg/make-server-capabilities)
        request-meta-object (e26eg/make-request-meta-object
                             {:protocol-version e26sd/protocol-version-max
                              :client-capabilities client-capabilities})
        request-id (eg/make-id)
        discover-request (e26eg/make-discover-request
                          {:id request-id
                           :request-meta-object request-meta-object})
        discover-result (-> discover-request
                            (rt/?server-info (es/make-info "Test server" "0.1.0"))
                            (rt/?server-capabilities server-capabilities)
                            (rt/?server-instructions "Test server instructions")
                            e26im/server-discover
                            u/do-await)]
    (testing "server/discover"
      (is (= {:result {:ttlMs 3600000,
                       :cacheScope "public",
                       :supportedVersions ["2026-07-28"],
                       :capabilities {},
                       :resultType "complete",
                       :instructions "Test server instructions"
                       :_meta {:io.modelcontextprotocol/serverInfo {:name "Test server"
                                                                    :version "0.1.0"}}}}
             discover-result)))))


(deftest ^:async skills-test
  (let [;; -- skill entities --
        resource-1 (e26eg/make-skill-resource
                    {:uri "skill://greeting/hello.md"
                     :digest "a591a6d40bf420404a011733cfb7b190"
                     :size 10})
        frontmatter (e26eg/make-skill-frontmatter
                     {:name "Hello world"
                      :description "Greeting skill - Hello World"})
        skill-1 (e26eg/make-skill
                 {:uri "skill://greeting/hello.md"
                  :frontmatter frontmatter
                  :resources [resource-1]})
        skill-1-handler (fn [{:keys [uri]}]
                          {:skill skill-1})
        skills-cap (-> [(cap/make-skill-item skill-1 skill-1-handler)]
                       ic/make-skills-capability)
        ;; -- plumbing --
        server-info (es/make-info "Test server" "0.1.0")
        client-capabilities (e26eg/make-client-capabilities)
        server-capabilities (e26eg/make-server-capabilities
                             {:skills skills-cap})
        request-meta-object (e26eg/make-request-meta-object
                             {:protocol-version e26sd/protocol-version-max
                              :client-capabilities client-capabilities})]
    (testing "skills/list"
      (let [skills-list-request (e26eg/make-list-skills-request
                                 {:id (eg/make-id)
                                  :request-meta-object request-meta-object})
            skills-list-result (-> skills-list-request
                                   (rt/?server-info server-info)
                                   (rt/?server-capabilities server-capabilities)
                                   e26im/skills-list
                                   u/do-await)]
        (is (ts/malli-validate e26sd/ListSkillsResult
                               (:result skills-list-result)))))
    (testing "skills/get"
      (let [skills-get-request (e26eg/make-get-skill-request
                                {:uri "skill://greeting/hello.md"
                                 :request-meta-object request-meta-object})
            skills-get-result (-> skills-get-request
                                  (rt/?server-info server-info)
                                  (rt/?server-capabilities server-capabilities)
                                  e26im/skills-get
                                  u/do-await)]
        (is (ts/malli-validate e26sd/GetSkillResult
                               (:result skills-get-result)))))))


(deftest ^:async skills-filesystem-test
  (let [skill-directory "resources/skills/travel-planning"
        skill-filename "SKILL.md"
        skill-item (-> skill-directory
                       (csf/make-skill-item-from-filesystem skill-filename)
                       u/do-await)
        ;; plumbing
        server-info (es/make-info "Test server" "0.1.0")
        client-capabilities (e26eg/make-client-capabilities)
        server-capabilities (cap/primitives->server-capabilities
                             {:skills [skill-item]})
        request-meta-object (e26eg/make-request-meta-object
                             {:protocol-version e26sd/protocol-version-max
                              :client-capabilities client-capabilities})]
    (testing "skills/list"
      (let [skills-list-request (e26eg/make-list-skills-request
                                 {:id (eg/make-id)
                                  :request-meta-object request-meta-object})
            skills-list-result (-> skills-list-request
                                   (rt/?server-info server-info)
                                   (rt/?server-capabilities server-capabilities)
                                   e26im/skills-list
                                   u/do-await)]
        (is (ts/malli-validate e26sd/ListSkillsResult
                               (:result skills-list-result)))))
    (testing "skills/get"
      (let [skill-name "travel-planning"  ; from SKILL.md frontmatter
            skill-file "SKILL.md"
            skill-prefix (format "skill://%s/" skill-name)
            skill-uri (str skill-prefix skill-file)
            skills-get-request (e26eg/make-get-skill-request
                                {:uri skill-uri
                                 :request-meta-object request-meta-object})
            skills-get-result (-> skills-get-request
                                  (rt/?server-info server-info)
                                  (rt/?server-capabilities server-capabilities)
                                  e26im/skills-get
                                  u/do-await)
            skills-resources (as-> skills-get-result $
                               (get-in $ [:result :skill :resources])
                               (sort-by :uri $)
                               (vec $))
            res-main-read-request (-> skill-uri
                                      eg/make-read-resource-request
                                      (es/as-era26-request request-meta-object))
            res-main-read-result (-> res-main-read-request
                                     (rt/?server-info server-info)
                                     (rt/?server-capabilities server-capabilities)
                                     im/resources-read
                                     u/do-await)
            res-main-txt-payload (-> (str skill-directory "/" skill-filename)
                                     slurp
                                     u/do-await)
            resource-any-name "resources/travel-guides/travel-tips.md"
            res-any-read-request (-> (str skill-prefix resource-any-name)
                                     eg/make-read-resource-request
                                     (es/as-era26-request request-meta-object))
            res-any-read-result (-> res-any-read-request
                                    (rt/?server-info server-info)
                                    (rt/?server-capabilities server-capabilities)
                                    im/resources-read
                                    u/do-await)
            res-any-payload (-> (str skill-directory "/" resource-any-name)
                                slurp
                                u/do-await)]
        (is (ts/malli-validate e26sd/GetSkillResult
                               (:result skills-get-result))
            "schema must match")
        (is (= {:name "travel-planning",
                :description
                "Helps users plan holidays, find destinations, and prepare travel itineraries."}
               (get-in skills-get-result [:result :skill :frontmatter]))
            "Skill frontmatter should match")
        (is (= [{:uri "skill://travel-planning/SKILL.md",
                 :digest
                 "sha256:10b4cea2190d08b154d67d1e315ee016ba76471f1c8b5ee010a2ef1973d2be16",
                 :size 917}
                {:uri
                 "skill://travel-planning/resources/budgeting/budget-guide.md",
                 :digest
                 "sha256:ab9103986514d553b7b5edc509f7a25397b723c90d19bf708e966c7260119742",
                 :size 218}
                {:uri
                 "skill://travel-planning/resources/budgeting/cost-estimates.md",
                 :digest
                 "sha256:91051a6672607aeef9b9a3d1d2cb8df19afa37cf2e1fc29f065e9eda75cc03f9",
                 :size 186}
                {:uri
                 "skill://travel-planning/resources/destinations/india.md",
                 :digest
                 "sha256:6246ac74e8806484eaf3d7f9faf99df7178d93575bd5fd5592d24fca205fa2eb",
                 :size 153}
                {:uri
                 "skill://travel-planning/resources/destinations/international.md",
                 :digest
                 "sha256:5ec38604a2fb1492c46f9d5231df1f63ec8d365b2408468430b00f66e63b7b6a",
                 :size 201}
                {:uri
                 "skill://travel-planning/resources/planning/itinerary-guide.md",
                 :digest
                 "sha256:ed22b1a65d8d1d5a32fad66282d89f9bbba0ff6f3555152b0c77d74e06b9aad9",
                 :size 149}
                {:uri
                 "skill://travel-planning/resources/planning/planning-checklist.md",
                 :digest
                 "sha256:6d7cdf74373d30d38f1968749f8f24bc88f24ec8e36acb132dc03ca93167c15d",
                 :size 114}
                {:uri
                 "skill://travel-planning/resources/travel-guides/safety-guidelines.md",
                 :digest
                 "sha256:bcbc4e1817e8a7258aad99a7c660a6a414a9aaa8e42e13f9c622f8635fb7742f",
                 :size 150}
                {:uri
                 "skill://travel-planning/resources/travel-guides/travel-tips.md",
                 :digest
                 "sha256:93b8cbced97f2590e01e42c34ce96b797b31199fe9045a521a600353685227d2",
                 :size 133}]
               skills-resources)
            "Skill resources should match")
        (is (= {:contents [{:uri skill-uri
                            :text res-main-txt-payload
                            :mimeType "text/markdown"}]}
               (:result res-main-read-result))
            "Main skill resource should be readable as a resource")
        (is (= {:contents [{:uri (str skill-prefix resource-any-name)
                            :text res-any-payload
                            :mimeType "text/markdown"}]}
               (:result res-any-read-result))
            "Any skill resource should be readable as a resource")))
    (testing "resources/directory/read"
      (let [request (e26eg/make-read-resource-directory-request
                     {:uri "skill://travel-planning/resources/travel-guides"
                      :request-meta-object request-meta-object})
            result (-> request
                       (rt/?server-info server-info)
                       (rt/?server-capabilities server-capabilities)
                       e26im/resources-directory-read
                       u/do-await)]
        (is (= [{:uri
                 "skill://travel-planning/resources/travel-guides/safety-guidelines.md",
                 :digest
                 "sha256:bcbc4e1817e8a7258aad99a7c660a6a414a9aaa8e42e13f9c622f8635fb7742f",
                 :size 150}
                {:uri
                 "skill://travel-planning/resources/travel-guides/travel-tips.md",
                 :digest
                 "sha256:93b8cbced97f2590e01e42c34ce96b797b31199fe9045a521a600353685227d2",
                 :size 133}]
               (as-> result $
                 (get-in $ [:result :resources])
                 (sort-by :uri $)
                 (vec $))))))))
