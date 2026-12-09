;   Copyright (c) Shantanu Kumar. All rights reserved.
;   The use and distribution terms for this software are covered by the
;   Eclipse Public License 1.0 (http://opensource.org/licenses/eclipse-1.0.php)
;   which can be found in the file LICENSE at the root of this distribution.
;   By using this software in any fashion, you are agreeing to be bound by
;   the terms of this license.
;   You must not remove this notice, or any other, from this software.


(ns plumcp.core.impl.impl-capability
  "MCP Capability definitions for client and server."
  (:require
   [clojure.set :as set]
   [plumcp.core.api.entity-gen :as eg]
   [plumcp.core.api.era26-entity-gen :as e26eg]
   [plumcp.core.protocol :as p]
   [plumcp.core.schema.era26-schema-defs :as e26sd]
   [plumcp.core.schema.json-rpc :as jr]
   [plumcp.core.schema.schema-defs :as sd]
   [plumcp.core.util :as u :refer [#?(:cljs format)]]))


;; ----- List capability helpers -----


(defn find-named-item
  "Find matching item from given list-item - all list items must be
   maps containing `:name` (or `name-key` argument) key."
  ([items-list item-name name-key]
   (->> items-list
        (some (fn [item]
                (when (= item-name (get item name-key))
                  item)))))
  ([items-list item-name]
   (find-named-item items-list item-name :name)))


(defn find-named-handler
  "Find handler fn from the matching list-item - all list items must be
   maps containing `:name` (or `name-key` argument) and `:handler` keys."
  ([items-list item-name name-key]
   (when-let [item (find-named-item items-list item-name name-key)]
     {:handler (:handler item)}))
  ([items-list item-name]
   (find-named-handler items-list item-name :name)))


(defn find-uri-handler
  "Find handler fn from the matching list-item - all list items must be
   maps containing `:uri` (and optional `:matcher`) and `:handler` keys."
  [items-list uri]
  (->> items-list
       (some (fn [item]
               (when-let [params (or (= uri (:uri item))
                                     (when-let [matcher (:matcher item)]
                                       (matcher uri)))]
                 (if (map? params)
                   {:params params
                    :handler (:handler item)}
                   {:handler (:handler item)}))))))


(defn call-named-handler [handler [_name args]]
  (handler args))


(defn make-listed-capability
  "Given arity-0 fn `(fn get-items-list-map [])->{method-name items-list}`
   and options, create an items list capability. The default `:find-handler`
   option expects every list-item to be a map with `{:handler (fn [args])}`.
   The map is stripped of `:handler` and `:matcher` keys in `obtain-list`.

   See: `find-named-handler`, `find-uri-handler`"
  [get-items-list-map & {:keys [declaration
                                get-extra-items-list-map
                                find-handler]
                         :or {declaration {:listChanged true}
                              get-extra-items-list-map (constantly {})
                              find-handler find-named-handler}}]
  (reify
    p/IMcpCapability
    (get-capability-declaration [_] declaration)
    p/IMcpListedCapability
    (obtain-list [_ method-name] (as-> (get-items-list-map) $
                                   (get $ method-name)
                                   (mapv #(dissoc % :handler :matcher)
                                         $)))
    p/IMcpListedExtraCapability
    (obtain-all  [_ method-name] (as-> (get-items-list-map) $
                                   (merge-with concat $
                                               (get-extra-items-list-map))
                                   (get $ method-name)
                                   (mapv #(dissoc % :handler :matcher)
                                         $)))
    p/IMcpInvokableCapability
    (find-handler [_ args] (as-> (get-items-list-map) $
                             (vals $)
                             (concat $ (vals (get-extra-items-list-map)))
                             (apply concat $)
                             (find-handler $ args)))))


;; List-Changed support


(def notif-makers
  "Map of {list-method-name notification-generator-fn}"
  {;; client
   sd/method-roots-list eg/make-roots-list-changed-notification
   ;; server
   sd/method-prompts-list eg/make-prompt-list-changed-notification
   sd/method-resources-list eg/make-resource-list-changed-notification
   sd/method-resources-templates-list eg/make-resource-list-changed-notification
   sd/method-tools-list eg/make-tool-list-changed-notification})


(defn run-list-changed-notifier
  "Given arguments as follows:
   - map {list-method-name listed-capability}
   - (fn notification-sender [])->nil
   and options:
   - :idle-mills
   - :condition-fn -- (fn condition-fn [])->boolean  -- continue loop?
   - :notification-options
   start a non-stop 'detect and send list-changed notifications' loop
   using the `notification-sender` fn, observing an idle period between
   idle detect-and-send iterations.
   Return an p/IStoppable instance (that may be used to break the loop)
   for lifecycle management."
  [listed-capability-map
   notification-sender
   & {:keys [^long idle-millis
             condition-fn
             notification-options]
      :or {idle-millis 100
           condition-fn (constantly true)
           notification-options {}}}]
  (let [meth-names (keys listed-capability-map)
        fetch-caps (fn []
                     (reduce-kv (fn [m method-name cap]
                                  (->> (p/obtain-list cap method-name)
                                       (assoc m method-name)))
                                {}
                                listed-capability-map))
        loop? (volatile! true)
        cache (atom (fetch-caps))
        check (fn thisfn []
                (when (and (deref loop?)
                           (condition-fn))
                  (let [cache-caps (deref cache)
                        fresh-caps (fetch-caps)]
                    (if (= fresh-caps cache-caps)
                      #?(:cljs (js/setTimeout thisfn idle-millis)
                         :clj (do
                                (Thread/sleep idle-millis)
                                (recur)))
                      (do
                        (-> (fn [each-method]
                              (let [method-caps (get fresh-caps each-method)]
                                (when (not= (get cache-caps each-method)
                                            method-caps)
                                  ;; update cache
                                  (swap! cache
                                         assoc each-method method-caps)
                                  ;; send notification
                                  (-> (get notif-makers each-method)
                                      (u/invoke notification-options)
                                      notification-sender))))
                            (run! meth-names))
                        (recur))))))]
    (doseq [each-method meth-names]
      (u/expected-enum! each-method notif-makers))
    (u/background
      (check))
    (reify p/IStoppable
      (stop! [_] (vreset! loop? false)))))


(def list-method-names
  "Map of capability keys to respective list-method names"
  {;; Client
   :roots [sd/method-roots-list]
   ;; Server
   :prompts [sd/method-prompts-list]
   :resources [sd/method-resources-list
               sd/method-resources-templates-list]
   :tools [sd/method-tools-list]})


(defn ^{:see [run-list-changed-notifier]} get-listed-capabilities
  "Make listed-capability-map for list-changed notifier."
  [capabilities listed-capability-keys]
  (let [server-method-names (select-keys list-method-names
                                         listed-capability-keys)]
    (->> (keys server-method-names)
         (select-keys (u/remove-vals nil? capabilities))
         (reduce-kv (fn [listed-caps cap-key the-cap]
                      (->> (repeat the-cap)
                           (zipmap (get server-method-names cap-key))
                           (merge listed-caps)))
                    {}))))


(defn ^{:see [run-list-changed-notifier]} get-server-listed-capabilities
  "Make listed-capability-map for MCP server."
  [server-capabilities]
  (get-listed-capabilities server-capabilities [:prompts
                                                :resources
                                                :tools]))


(defn ^{:see [run-list-changed-notifier]} get-client-listed-capabilities
  "Make listed-capability-map for MCP client."
  [client-capabilities]
  (get-listed-capabilities client-capabilities [:roots]))


;; --- Listed capability helpers ---


(defn items->list-applier
  "Return list applier function for given capability items."
  [items]
  (condp u/invoke items
    u/derefable? #(deref items)
    u/sequence?  (constantly (vec items))
    nil?         (constantly [])
    fn?          items
    (->> "items to be a vector, or deref'able or a no-arg function"
         (u/expected! items))))


;; --- Client capability ---


(declare make-roots-capability)


(defn ^{:see [make-roots-capability]} make-roots-capability-item
  "Make a roots capability item. A collection of such items may be used
   to build roots capability."
  [^{:see [eg/make-root]} root-definition]
  root-definition)


(defn make-roots-capability
  "Make roots capability from the given root capability items coerced as
   `(fn [])->roots-capability-items`:
   - root capability items (either of the following)
     - vector of root items
     - deref'able vector of root items (e.g. atom)
     - arity-0 function returning a vector of root items"
  [^{:see [make-roots-capability-item]} get-roots-capability-items]
  (let [f-root-items (-> get-roots-capability-items
                         items->list-applier)]
    (make-listed-capability (fn [] {sd/method-roots-list
                                    (f-root-items)}))))


(defn make-sampling-capability
  "Given function `(fn [create-message-request])->create-message-result`
   or sampling-config map {:handler f :tools optional-tools-declaration}
   make sampling capability."
  [^{:see [eg/make-create-message-request
           eg/make-create-message-result]} sampling-config]
  (let [{:keys [handler
                ; :context is soft-deprecated, so unsupported
                tools]} (if (fn? sampling-config) ; backward compatible
                          {:handler sampling-config}
                          sampling-config)
        decl (-> {}
                 (u/assoc-some :tools (when tools
                                        {})))]
    (reify
      p/IMcpCapability
      (get-capability-declaration [_] decl)
      p/IMcpSampling
      (get-sampling-response [_ request] (handler request)))))


(defn make-elicitation-capability
  "Given function `(fn [elicit-request])->elicit-result` make elicitation
   capability."
  [^{:see [eg/make-elicit-request
           eg/make-elicit-result]} f]
  (reify
    p/IMcpCapability
    (get-capability-declaration [_] {})
    p/IMcpElicitation
    (get-elicitation-response [_ request] (f request))))


;; --- Server capability ---


(def logging-capability
  (reify
    p/IMcpCapability
    (get-capability-declaration [_] {})))


(def default-client-skills-capability
  "Default client capability for skills."
  (reify
    p/IMcpCapability
    (get-capability-declaration [_] {})))


(defn make-tasks-capability
  [& {:keys [list
             cancel
             requests]
      :or {list {}
           cancel nil  ; disable by default
           requests {}}}]
  (let [declaration (-> {}
                        (u/assoc-some :list list
                                      :cancel cancel
                                      :requests requests))]
    (reify
      p/IMcpCapability
      (get-capability-declaration [_] declaration))))


(def default-client-tasks-capability
  "Default client capability for tasks, which enables everything."
  (make-tasks-capability {:list {}
                          :cancel nil  ; disable by default
                          :requests {:sampling {:createMessage {}}
                                     :elicitation {:create {}}}}))


(def default-server-tasks-capability
  "Default server capability for tasks, which enables everything."
  (make-tasks-capability {:list {}
                          :cancel nil  ; disable by default
                          :requests {:tools {:call {}}}}))


(declare make-prompts-capability)


(defn ^{:see [make-prompts-capability]} make-prompts-capability-item
  "Make a prompts capability item. A collection of such items may be used
   to build prompts capability. The capability item is made by associating
   `(fn get-prompt-handler [kwargs-map])->get-prompt-result` with a prompt
   definition."
  [^{:see [eg/make-prompt]} prompt-definition
   ^{:see [eg/make-get-prompt-request
           eg/make-get-prompt-result]} get-prompt-handler]
  (-> prompt-definition
      (assoc :handler get-prompt-handler)))


(defn make-prompts-capability
  "Make prompts capability from the given prompt capability items
   coerced as `(fn [])->prompts-capability-items`:
   - prompt capability items (either of the following)
     - vector of prompt items
     - deref'able vector of prompt items (e.g. atom)
     - arity-0 function returning a vector of prompt items"
  [^{:see [make-prompts-capability-item]} get-prompts-capability-items]
  (let [f-prompt-items (-> get-prompts-capability-items
                           items->list-applier)]
    (make-listed-capability (fn [] {sd/method-prompts-list
                                    (f-prompt-items)}))))


(declare make-resources-capability)


(defn ^{:see make-resources-capability} make-resources-capability-resource-item
  "Make a resources capability (resource) item. A collection of such items
   may be used to build resources capability. The capability item is made by
   associating `(fn read-resource-handler [kwargs-map])->read-resource-result`
   with a resource definition."
  [^{:see [eg/make-resource]} resource-definition
   ^{:see [eg/make-read-resource-request
           eg/make-read-resource-result]} read-resource-handler]
  (-> resource-definition
      (assoc :handler read-resource-handler)))


(defn add-uri-template-matcher
  "Add a URI-template matcher that returns a map of {param-keyword param-val}"
  [m]
  (u/expected! (:uriTemplate m) string?
               ":uriTemplate value in map to be a string")
  (letfn [(make-matcher [ut]
            (let [param-names (u/uri-template->variable-names ut)
                  param-regex (u/uri-template->matching-regex ut)]
              (fn uri-template-matcher [uri]
                (when-let [[_ & param-vals] (re-matches param-regex uri)]
                  (-> (map keyword param-names)
                      (zipmap param-vals))))))]
    (let [ut (:uriTemplate m)]
      (update m :matcher (fn [old]
                           (or old
                               (make-matcher ut)))))))


(defn ^{:see [make-resources-capability]}
  make-resources-capability-resource-template-item
  "Make a resources capability (resource template) item. A collection of such
   items may be used to build resources capability. The capability item is made
   by associating `(fn read-resource-handler [kwargs-map])->read-resource-result`
   with a resource definition."
  [^{:see [eg/make-resource-template]} resource-template-definition
   ^{:see [eg/make-read-resource-request
           eg/make-read-resource-result]} read-resource-handler]
  (-> resource-template-definition
      (assoc :handler read-resource-handler)
      (set/rename-keys {:uri :uriTemplate})
      (add-uri-template-matcher)))


(defn make-resources-capability
  "Make resources capability from given resource and resource-template
   capability items coerced as
   - `(fn [])->resources-capability-resource-items` and
   - `(fn [])->resources-capability-resource-template-items`
   The arguments allowed are:
   - resource items (either of the following)
     - vector of resource items
     - deref'able vector of resource items (e.g. atom)
     - arity-0 function returning a vector of resource items
   - resource-template items (either of the following)
     - vector of resource-template items
     - deref'able vector of resource-template items (e.g. atom)
     - arity-0 function returning a vector of resource-template items"
  [^{:see [make-resources-capability-resource-item]}
   get-resources-capability-resource-items
   ^{:see [make-resources-capability-resource-template-item]}
   get-resources-capability-resource-template-items
   & {:keys [declaration
             get-extra-resource-items           ; excluded from resources/list response
             get-extra-resource-template-items  ; excluded from resources/templates/list response
             find-handler]
      :or {declaration {:listChanged true
                        :subscribe true}
           get-extra-resource-items (constantly [])
           get-extra-resource-template-items (constantly [])
           find-handler find-uri-handler}}]
  (let [f-resource-items (-> get-resources-capability-resource-items
                             items->list-applier)
        f-template-items (-> get-resources-capability-resource-template-items
                             items->list-applier)
        f-extra-resource-items (-> get-extra-resource-items
                                   items->list-applier)
        f-extra-template-items (-> get-extra-resource-template-items
                                   items->list-applier)]
    (-> (fn [] {sd/method-resources-list
                (f-resource-items)
                sd/method-resources-templates-list
                (f-template-items)})
        (make-listed-capability {:declaration declaration
                                 :get-extra-items-list-map (fn []
                                                             {sd/method-resources-list (f-extra-resource-items)
                                                              sd/method-resources-templates-list (f-extra-template-items)})
                                 :find-handler find-handler}))))


(def empty-resources-capability (make-resources-capability [] []))


(declare make-tools-capability)


(defn ^{:see [make-tools-capability]} make-tools-capability-item
  "Make a tools capability item. A collection of such items may be
   used to build tools capability. The capability item is made by
   associating `(fn call-tool-handler [kwargs-map])->call-tool-result`
   with a tool definition."
  [^{:see [eg/make-tool]} tool-definition
   ^{:see [eg/make-call-tool-request
           eg/make-call-tool-result]} call-tool-handler]
  (-> tool-definition
      (assoc :handler call-tool-handler)))


(defn make-tools-capability
  "Make tools capability from the given tool capability items
   coerced as `(fn [])->tools-capability-items`:
   - tool capability items (either of the following)
     - vector of tool items
     - deref'able vector of tool items (e.g. atom)
     - arity-0 function returning a vector of tool items"
  [^{:see [make-tools-capability-item]} get-tools-capability-items]
  (let [f-tool-items (-> get-tools-capability-items
                         items->list-applier)]
    (-> (fn [] {sd/method-tools-list
                (f-tool-items)})
        (make-listed-capability {}))))


(defn make-completions-capability
  "Make completion capability from given prompt/resource refs/factory-fns
   and respective completion handlers `(fn [ref arg])->completion-result`."
  [^{:see [sd/PromptReference
           eg/make-prompt-reference]} get-prompt-refs
   ^{:see [sd/ResourceTemplateReference
           eg/make-resource-template-reference]} get-resource-refs
   & {:keys [find-prompt-item
             find-resource-item]
      :or {find-prompt-item find-named-item
           find-resource-item (fn [items-list item-uri]
                                (find-named-item items-list item-uri
                                                 :uri))}}]
  (let [err-format "'%s' to be a (fn []) or a collection"
        coll->fn (fn [arg arg-name]
                   (condp u/invoke arg
                     fn?   arg
                     coll? (constantly arg)
                     (u/expected! arg (format err-format arg-name))))
        get-prompt-refs (coll->fn get-prompt-refs "get-prompt-refs")
        get-resource-refs (coll->fn get-resource-refs "get-resource-refs")]
    (reify
      p/IMcpCapability
      (get-capability-declaration [_] {})
      p/IMcpCompletion
      (completion-complete [_ complete-ref complete-arg]
        (case (:type ^{:see [sd/CompleteRequest
                             sd/CompleteResult]} complete-ref)
          ;; -- prompt refs --
          "ref/prompt"
          (let [prompt-refs (get-prompt-refs)]
            (if-let [prompt-ref (find-prompt-item prompt-refs
                                                  (:name complete-ref))]
              (-> (:handler prompt-ref)
                  (u/invoke {:ref prompt-ref
                             :argument complete-arg}))
              (jr/jsonrpc-failure
               sd/error-code-invalid-params
               "Invalid or unsupported ref/prompt name"
               {:valid (mapv :name prompt-refs)})))
          ;; -- resource refs --
          "ref/resource"
          (let [resource-refs (get-resource-refs)]
            (if-let [resource-ref (find-resource-item resource-refs
                                                      (:uri complete-ref))]
              (-> (:handler resource-ref)
                  (u/invoke {:ref resource-ref
                             :argument complete-arg}))
              (jr/jsonrpc-failure
               sd/error-code-invalid-params
               "Invalid or unsupported ref/resource URI/template"
               {:valid (mapv :uri resource-refs)})))
          (u/expected! complete-ref
                       "prompt or resource reference under :type"))))))


(declare make-skills-capability)


(defn ^{:see make-skills-capability} make-skills-capability-item
  "Make a skills capability item. A collection of such items is used to
   build skills capability. The capability item is made by associating
   `(fn skills-get-handler [kwargs-map])->skills-get-result` with a
   skill definition."
  [^{:see [e26eg/make-skill]} skill-definition
   ^{:see [e26eg/make-get-skill-request
           e26eg/make-get-skill-result]} skills-get-handler]
  (-> skill-definition
      (assoc :handler skills-get-handler)))


(defn make-skills-capability
  "Make skills capability from given skill capability items coerced as
   - `(fn [])->skills-capability-items`
   The arguments allowed are:
   - skill items (either of the following)
     - vector of skill items
     - deref'able vector of skill items (e.g. atom)
     - arity-0 function returning a vector of skill items"
  [^{:see [make-skills-capability-item]}
   get-skills-capability-items
   & {:keys [declaration
             find-handler]
      :or {declaration {:directoryRead true}
           find-handler find-uri-handler}}]
  (let [f-skill-items (-> get-skills-capability-items
                          items->list-applier)]
    (-> (fn [] {e26sd/method-skills-list
                (f-skill-items)})
        (make-listed-capability {:declaration declaration
                                 :find-handler find-handler}))))


;; --- Client/Server capabilities ---


(def default-client-capabilities {:experimental nil
                                  :skills       default-client-skills-capability
                                  :tasks        default-client-tasks-capability
                                  :roots        nil
                                  :sampling     nil
                                  :elicitation  nil})


(def default-server-capabilities {:experimental nil
                                  :skills       nil
                                  :tasks        default-server-tasks-capability
                                  :logging      logging-capability
                                  :completions  nil
                                  :prompts      nil
                                  :resources    nil
                                  :tools        nil})


;; ~~ Reads ~~

;; Client

(defn get-capability-roots       [capabilities] (get capabilities :roots))
(defn get-capability-sampling    [capabilities] (get capabilities :sampling))
(defn get-capability-elicitation [capabilities] (get capabilities :elicitation))


;; Server

(defn get-capability-logging     [capabilities] (get capabilities :logging))
(defn get-capability-completions [capabilities] (get capabilities :completions))
(defn get-capability-prompts     [capabilities] (get capabilities :prompts))
(defn get-capability-resources   [capabilities] (get capabilities :resources))
(defn get-capability-tools       [capabilities] (get capabilities :tools))

(defn get-capability-skills      [capabilities] (get capabilities :skills))

;; Client & Server

(defn get-capability-experimental [capabilities] (get capabilities
                                                      :experimental))
(defn get-capability-tasks [capabilities] (get capabilities :tasks))

;; ~~ Updates ~~

(defn- update-capability
  [capabilities type capability]
  (if (contains? capabilities type)
    (assoc capabilities type capability)
    capabilities))


;; Client


(defn update-roots-capability
  [capabilities capability]
  (update-capability capabilities :roots capability))


(defn update-sampling-capability
  [capabilities capability]
  (update-capability capabilities :sampling capability))


(defn update-elicitation-capability
  [capabilities capability]
  (update-capability capabilities :elicitation capability))


;; Server


(defn update-logging-capability
  [capabilities capability]
  (update-capability capabilities :logging capability))


(defn update-completions-capability
  [capabilities capability]
  (update-capability capabilities :completions capability))


(defn update-prompts-capability
  [capabilities capability]
  (update-capability capabilities :prompts capability))


(defn update-resources-capability
  [capabilities capability]
  (update-capability capabilities :resources capability))


(defn update-tools-capability
  [capabilities capability]
  (update-capability capabilities :tools capability))


;; Client & Server


(defn update-experimental-capability
  [capabilities capability]
  (update-capability capabilities :experimental capability))


(defn update-skills-capability
  [capabilities capability]
  (update-capability capabilities :skills capability))


;; --- Client/Server capability declaration ---


(defn capability->declaration [capability]
  (and capability
       (p/get-capability-declaration capability)))


(defn get-client-capability-declaration
  "Get capability properties from corresponding client capabilities map
   structured as {<kw-name> <capability>}. The `kw-name` is either of:
   ```
   :experimental
   :roots
   :sampling
   :elicitation
   :skills
   :tasks
   ```"
  [client-capabilities & {:keys [mcp-era]
                          :or {mcp-era e26sd/mcp-era25}}]
  (let [{:keys [experimental
                roots
                sampling
                elicitation
                skills
                tasks]} client-capabilities]
    (if (= mcp-era e26sd/mcp-era26)
      ;; Era26 - Modern era
      (->> (u/assoc-some {}
                         e26sd/key-extension-skills (capability->declaration skills)
                         e26sd/key-extension-tasks  (capability->declaration tasks))
           (u/only-when not-empty)
           (u/assoc-some {}  ; extensions
                         :experimental (capability->declaration experimental)
                         :roots        (capability->declaration roots)
                         :sampling     (capability->declaration sampling)
                         :elicitation  (capability->declaration elicitation)
                         :extensions))
      ;; Era25 - Legacy era
      (u/assoc-some {}
                    :experimental (capability->declaration experimental)
                    :tasks        (capability->declaration tasks)
                    :roots        (capability->declaration roots)
                    :sampling     (capability->declaration sampling)
                    :elicitation  (capability->declaration elicitation)))))


(defn get-server-capability-declaration
  "Get capability properties from corresponding server capabilities map
   structured as {<kw-name> <capability>}. The `kw-name` is either of:
   ```
   :experimental
   :logging
   :completions
   :prompts
   :resources
   :tools
   :skills
   :tasks
   ```"
  [server-capabilities & {:keys [mcp-era]
                          :or {mcp-era e26sd/mcp-era25}}]
  (let [{:keys [experimental
                logging
                completions
                prompts
                resources
                tools
                skills
                tasks]} server-capabilities]
    (if (= mcp-era e26sd/mcp-era26)
      ;; Era26 - Modern era
      (->> (u/assoc-some {}  ; extensions
                         e26sd/key-extension-skills (capability->declaration skills)
                         e26sd/key-extension-tasks  (capability->declaration tasks))
           (u/only-when not-empty)
           (u/assoc-some {}
                         :experimental (capability->declaration experimental)
                         :logging      (capability->declaration logging)
                         :completions  (capability->declaration completions)
                         :prompts      (capability->declaration prompts)
                         :resources    (capability->declaration (if (and (some? skills)
                                                                         (nil? resources))
                                                                  empty-resources-capability
                                                                  resources))
                         :tools        (capability->declaration tools)
                         :extensions))
      ;; Era25 - Legacy era
      (u/assoc-some {}
                    :experimental (capability->declaration experimental)
                    :logging      (capability->declaration logging)
                    :tasks        (capability->declaration tasks)
                    :completions  (capability->declaration completions)
                    :prompts      (capability->declaration prompts)
                    :resources    (capability->declaration resources)
                    :tools        (capability->declaration tools)))))
