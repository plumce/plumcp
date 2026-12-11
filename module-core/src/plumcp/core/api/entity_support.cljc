;   Copyright (c) Shantanu Kumar. All rights reserved.
;   The use and distribution terms for this software are covered by the
;   Eclipse Public License 1.0 (http://opensource.org/licenses/eclipse-1.0.php)
;   which can be found in the file LICENSE at the root of this distribution.
;   By using this software in any fashion, you are agreeing to be bound by
;   the terms of this license.
;   You must not remove this notice, or any other, from this software.


(ns plumcp.core.api.entity-support
  "Convenience fns for making schema entities."
  (:require
   [plumcp.core.api.entity-gen :as eg]
   [plumcp.core.api.era26-entity-gen :as e26eg]
   [plumcp.core.constant :as const]
   [plumcp.core.schema.schema-defs :as sd]
   [plumcp.core.util :as u]))


;; --- Initialization ---


(defn make-info
  "Make (server or client) implementation info."
  ([name version]
   (eg/make-implementation name version))
  ([name version title-or-options]
   (if (string? title-or-options)
     (eg/make-implementation name version {:title title-or-options})
     (eg/make-implementation name version title-or-options))))


;; --- Prompts ---


(defn make-text-prompt-message
  [role-string text]
  (eg/make-prompt-message role-string
                          (eg/make-text-content text {})))


(defn make-image-prompt-message
  [role-string image mime-type]
  (eg/make-prompt-message role-string
                          (eg/make-image-content image mime-type {})))


(defn make-audio-prompt-message
  [role-string audio mime-type]
  (eg/make-prompt-message role-string
                          (eg/make-audio-content audio mime-type {})))


(defn prompt-message->get-prompt-result
  [prompt-message]
  (-> (u/as-vec prompt-message)
      eg/make-get-prompt-result))


;; --- Resources ---


(defn make-text-resource-result
  "Make single text based read-resource result."
  ([uri text mime-type]
   (-> [(eg/make-text-resource-contents uri text {:mime-type mime-type})]
       (eg/make-read-resource-result {})))
  ([uri text]
   (make-text-resource-result uri text nil)))


(defn make-blob-resource-result
  "Make single BLOB based read-resource result."
  ([uri blob mime-type]
   (-> [(eg/make-blob-resource-contents uri blob {:mime-type mime-type})]
       (eg/make-read-resource-result {})))
  ([uri blob]
   (make-blob-resource-result uri blob nil)))


;; --- Tools ---


(defn make-text-tool-result
  "Make single text call-tool result."
  [text]
  (-> text
      eg/make-text-content
      vector
      eg/make-call-tool-result))


(defn make-text-tool-result-error
  "Make single text call-tool result as an error."
  [text]
  (-> text
      eg/make-text-content
      vector
      (eg/make-call-tool-result {:error? true})))


(defn make-image-tool-result
  "Make single image call-tool result."
  [image mime-type]
  (-> image
      (eg/make-image-content mime-type)
      vector
      eg/make-call-tool-result))


(defn make-audio-tool-result
  "Make single audio call-tool result."
  [audio mime-type]
  (-> audio
      (eg/make-audio-content mime-type)
      vector
      eg/make-call-tool-result))


(defn make-resource-link-tool-result
  "Make single resource-link call-tool result."
  [resource-uri resource-name]
  (-> resource-uri
      (eg/make-resource-link resource-name)
      vector
      eg/make-call-tool-result))


(defn make-text-resource-tool-result
  "Make single text resource call-tool result."
  [uri text]
  (-> (eg/make-text-resource-contents uri text)
      eg/make-embedded-resource
      vector
      eg/make-call-tool-result))


(defn make-blob-resource-tool-result
  "Make single blob resource call-tool result."
  [uri blob]
  (-> (eg/make-blob-resource-contents uri blob)
      eg/make-embedded-resource
      vector
      eg/make-call-tool-result))


;; --- Sampling ---


(defn ^{:see [eg/make-sampling-message]} make-sampling-text-message
  "Make sampling message from given role, text (content) and options."
  [role text & {:as options}]
  (->> (eg/make-text-content text options)
       (eg/make-sampling-message role)))


(defn ^{:see [eg/make-create-message-request]}
  make-sampling-text-message-request
  "Make sampling message request from given role, text (content) and
   options."
  [role text max-token-count & {:as options}]
  (-> (make-sampling-text-message role text options)
      vector
      (eg/make-create-message-request max-token-count options)))


(defn ^{:see [eg/make-create-message-result]}
  make-sampling-text-message-result
  "Make sampling message result from given model-name, role, text (content)
   and options."
  [model-name role text & {:as options}]
  (eg/make-create-message-result model-name role
                                 (eg/make-text-content text options)
                                 options))


;; --- Tasks ---


(defn ^{:see [eg/make-task]} make-working-task
  "Make a new task with 'working' status."
  [& {:as opts}]
  (eg/make-task sd/task-status-working opts))


(defn clean-task
  "Clean a task, removing any metadata."
  [task]
  (-> task
      (dissoc const/meta-key)))


(defn task-state-terminal?
  "Return true if the given task has a terminal status, false otherwise."
  [^{:see [sd/Task]} task]
  (-> (:status task)
      #{sd/task-status-cancelled
        sd/task-status-completed
        sd/task-status-failed}))


(defn ^{:see [eg/make-task]} update-task
  "Update task using `(apply f task args)` along with last-updated
   timestamp."
  [^{:see [sd/Task]} task f & args]
  (-> (apply f task args)
      (assoc :lastUpdatedAt (u/now-iso8601-utc))))


(defn update-task-status
  "Update task status unless task is already in terminal state."
  [^{:see [sd/Task]} task new-status]
  (if (task-state-terminal? task)  ; is task already in terminal state
    task        ; do not update task that is already in terminal state
    (update-task task
                 assoc :status new-status)))


(defn update-task-status-to-input-required
  "Update task status from 'working' to 'input-required'."
  [^{:see [sd/Task]} task]
  (if (= sd/task-status-working (:status task))
    (update-task-status task sd/task-status-input-required)
    task))


(defn update-task-status-to-completed
  "Update task status to 'completed' unless task is already in a
   terminal state."
  [^{:see [sd/Task]} task result]
  (let [updated-task (update-task-status task sd/task-status-completed)]
    (if (= updated-task task)  ; update did not happen?
      task
      (assoc-in updated-task [const/meta-key :result] result))))


(defn update-task-status-to-failed
  "Update task status to 'failed' unless task is already in a
   terminal state."
  [^{:see [sd/Task]} task error]
  (let [updated-task (update-task-status task sd/task-status-failed)]
    (if (= updated-task task)  ; update did not happen?
      task
      (assoc-in updated-task [const/meta-key :error] error))))


(defn update-task-status-to-cancelled
  "Update task status to 'cancelled' unless task is already in a
   terminal state."
  [^{:see [sd/Task]} task]
  (update-task-status task sd/task-status-cancelled))


(defn get-task-status
  "Return current status of the task."
  [^{:see [sd/Task]} task]
  (:status task))


(defn get-task-result
  "Return task result, assuming the task is already in 'completed' state."
  [^{:see [sd/Task]} task]
  (get-in task [const/meta-key :result]))


(defn get-task-error
  "Return task error, assuming the task is already in 'failed' state."
  [^{:see [sd/Task]} task]
  (get-in task [const/meta-key :error]))


;; --- Era conversion ---


(defn as-era26-request
  [era25-request request-meta-object]
  (-> era25-request
      (assoc :request-meta-object request-meta-object)
      (e26eg/make-jsonrpc-request)))
