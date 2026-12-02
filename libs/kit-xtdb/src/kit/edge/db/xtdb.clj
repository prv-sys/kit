(ns kit.edge.db.xtdb
  (:require
    [xtdb.node :as xtn]
    [integrant.core :as ig]))

;; XTDB 2.x starts in-process nodes from `xtdb.node` (1.x had `xtdb.api/start-node`).
;; An empty config map gives an in-memory node.
(defmethod ig/init-key :db.xtdb/node
  [_ config]
  (xtn/start-node config))

(defmethod ig/halt-key! :db.xtdb/node
  [_ xtdb-node]
  (.close xtdb-node))
